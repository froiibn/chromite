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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKeyColumnTable;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPScriptObjectExt2;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBECommandReflector;
import com.seizia.chromite.model.edit.DBEObjectMaker;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.DBERegistry;
import com.seizia.chromite.model.edit.DBEStructEditor;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext;
import com.seizia.chromite.model.impl.edit.AbstractObjectManager;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLCreateTableKeys;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableColumnManager;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDataTypeConverter;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLSecurityPolicies;
import com.seizia.chromite.model.struct.DBSAttributeCollation;
import com.seizia.chromite.model.struct.DBSAttributeGenerated;
import com.seizia.chromite.model.struct.DBSCollationProvider;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBSTypedObjectEx;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.DBSTypedObjectExt2;
import com.seizia.chromite.model.struct.DBSTypedObjectExt3;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertySourceEditable;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Makes the script that turns the target schema into the source for the selected items of a compare (it does not run it).
 *
 * 설계:
 * <ul>
 *     <li>문장은 가능한 한 대상 드라이버의 객체 관리자({@link SQLObjectEditor})가 만든다. 객체 탐색기의 Delete·테이블 디자이너와 같은 경로로,
 *     버려지는 명령 묶음({@link AbstractCommandContext})에 명령을 넣고 실행 동작을 글로 읽은 뒤 {@link DBECommandContext#resetChanges}로
 *     바꾼 속성을 되돌린다. 지우고 만드는 객체는 탐색기와 함께 쓰는 모델에 넣거나 빼지 않는다({@link #newContext}): 스크립트를 만드는
 *     동안 탐색기가 다시 읽으면 되돌린 객체가 두 번 남았다. 그래서 DB마다 다른 문법(SQL Server 기본값 제약 조건 다시 만들기, PostgreSQL {@code ALTER COLUMN … TYPE},
 *     MySQL {@code MODIFY}, 인자가 붙는 PostgreSQL {@code DROP FUNCTION})을 드라이버가 정한다.
 *     <ul>
 *         <li>지우기(모든 종류): 관리자의 {@code deleteObject}.</li>
 *         <li>새 테이블, 열 더하기: 관리자의 {@code createNewObject}로 대상에 만들고 원본 열의 이름·형식·NOT NULL·기본값·자동 생성을 넣는다
 *         (데이터 옮기기의 새 테이블과 같은 방법, {@code DatabaseTransferUtils.generateStructTableDDL}).</li>
 *         <li>열 바꾸기: 대상 열의 속성(형식, {@code required}, {@code defaultValue})을 {@link PropertySourceEditable}로 바꿔 관리자의 변경 명령을 만든다
 *         (테이블 디자이너와 같음). 형식 속성은 드라이버마다 이름이 달라 {@code fullTypeName}, {@code dataType}+길이·정밀도·소수 자릿수,
 *         {@code typeName} 순서로 편집할 수 있는 것을 쓴다.</li>
 *         <li>시퀀스 바꾸기: 원본과 다른 옵션({@link SchemaComparer#getChangedSequenceOptions})을 같은 방법으로 대상 시퀀스에 넣는다(Properties 화면과 같음).
 *         관리자가 바뀐 절만 쓰는 {@code ALTER SEQUENCE}를 만든다. 현재 값·시작값은 옵션이 아니어서 시퀀스가 다시 시작하지 않는다.
 *         관리자가 바꾸지 못하면 증가값·최솟값·최댓값은 표준 절({@code INCREMENT BY/MINVALUE/MAXVALUE})로, 나머지는 주석으로 남긴다.
 *         값의 형식은 관리자가 바꾸지 못하면 PostgreSQL에서만 {@code ALTER SEQUENCE … AS <형식> MINVALUE … MAXVALUE …}로 바꾸고(현재 값은 그대로),
 *         다른 DB(SQL Server는 형식을 바꿀 수 없다)는 주석을 남긴다. 지우고 다시 만들면 시퀀스가 처음부터 다시 시작하므로 그렇게 하지 않는다.</li>
 *         <li>스키마에 속한 사용자 정의 형식(같은 종류 DB, {@link SchemaComparer#getSchemaTypeName}): 원본 형식의 스키마를 대상 이름으로 바꾼
 *         {@code 스키마.형식}을 새 열에 넣고, 드라이버가 대상에서 그 형식을 찾았는지 열의 형식으로 확인한다. 이미 있는 열은 대상 테이블의
 *         새 열(이 문맥과 함께 되돌림)로 형식을 찾은 뒤 바꾼다. 데이터 원본 전체에서 이름으로 찾으면 SQL Server는 시스템 형식만 알아
 *         다른 형식으로 썼다. 대상에 없으면 다른 형식으로 바꿔 쓰지 않고 열(새 테이블이면 테이블)을 빼고 주석을 남긴다.
 *         시퀀스의 형식과 루틴의 매개변수·반환 형식({@link SchemaComparer#getDefinitionTypeNames})도 같은 이름(정의 글과 같은 바꾸기)을
 *         대상 테이블 하나(새로 만들어 함께 되돌림)의 새 열로 찾아, 없으면 그 시퀀스·루틴을 빼고 주석을 남긴다(바꾸는 루틴은 대상의 것을
 *         지우지 않는다). 스키마를 대상 이름으로 바꾸는 것은 원본 스키마의 형식뿐이고 다른 스키마({@code dbo}, 공유 스키마)의 형식은 그 이름 그대로다.</li>
 *     </ul></li>
 *     <li>자동 생성(AUTO_INCREMENT, IDENTITY): 드라이버의 열 속성({@code identity}, 없으면 {@code autoGenerated})을 같은 방법으로 넣는다.
 *     같은 종류 DB에서는 원본 값을, 다른 종류 사이에서는 "DB가 값을 만드는가"를 대상 속성의 형식(참/거짓, PostgreSQL의 종류)으로 바꿔 넣는다.
 *     저장된 열에서도 바꿀 수 있는 속성(MySQL)은 키를 만든 뒤 열 변경으로 쓴다. MySQL은 키가 아닌 열의 AUTO_INCREMENT를 받지 않는데(1075)
 *     이 스크립트는 키를 CREATE TABLE 뒤에 더하기 때문이다. 새 열에서만 정할 수 있는 속성(SQL Server IDENTITY, PostgreSQL·Oracle identity)은
 *     CREATE에 넣고, 이미 있는 열은 바꾸지 못한다는 주석을 남긴다. 같은 종류 DB에서는 드라이버가 알려 주는 시작값·증가값
 *     (SQL Server {@code IDENTITY(seed, increment)})도 새 열에 넣는다.</li>
 *     <li>관리자가 없는 것은 표준 SQL로 만든다: 기본 키·UNIQUE·외래 키 더하기({@code ALTER TABLE … ADD [CONSTRAINT] PRIMARY KEY/UNIQUE/FOREIGN KEY}),
 *     같은 종류 DB에서 키가 서버의 인덱스이고 그 인덱스가 선언의 일부를 정하는 키({@code DBSTableConstraint.getKeyIndex}: SQL Server)는
 *     원본 드라이버의 키 선언({@link #getKeyDeclaration}: 원본 테이블의 DDL과 같은 {@code CONSTRAINT … PRIMARY KEY NONCLUSTERED (… DESC) ON …}),
 *     인덱스 만들기({@code CREATE [UNIQUE] INDEX … ON … (…)}, 같은 종류 DB에서 원본 정의가 있으면 그 정의). 뷰·루틴·트리거·시퀀스 만들기는 같은 종류 DB에서만 원본 정의를
 *     대상 스키마 이름으로 바꿔 쓴다({@link SchemaNameMapper}). 바꾸기는 루틴·트리거의 정의가 {@code CREATE OR REPLACE/ALTER}면 그것만,
 *     아니면 대상 객체를 지우고 다시 만든다. 뷰는 드라이버가 그 자리에서 바꾸는 글({@link DBPScriptObject#OPTION_OBJECT_ALTER}: SQL Server
 *     {@code ALTER VIEW}, PostgreSQL {@code CREATE OR REPLACE VIEW})을 주면 그 글로 바꾼다. 뷰를 지우면 대상이 그 뷰에 둔 권한·트리거·주석·규칙을
 *     잃고, 그 뷰를 읽는 뷰가 있으면 DROP이 실패하기 때문이다. 그 글을 쓰지 못하는 뷰(열을 그대로 두어야 하는 방언
 *     ({@code SQLDialect.isViewReplaceKeepingColumns})에서 열이 바뀜, 스크립트가 그 뷰가 읽는 테이블의 열·기본 키를 지우거나 바꾸거나
 *     테이블을 지움)는 전처럼 지우고 다시 만들고, 그 앞에 잃는 것을 알리는 주석을 쓴다. 뷰 아래의 테이블을 바꿀 수 있는 방언
 *     ({@code SQLDialect.isTableChangeUnderViewAllowed}, Oracle: 뷰는 INVALID가 되고 바꾸는 글이 다시 VALID로 만든다)에서는 테이블 때문에
 *     지우지 않는다. 바꾸는 글은 테이블 변경 뒤에 온다. 그 글이 없는 드라이버의 뷰는 전처럼 지우고 다시 만든다.
 *     DDL이 뒤에 인덱스를 쓰는 뷰({@link DBPScriptObject#OPTION_SKIP_INDEXES}를 받는 뷰: SQL Server 인덱스된 뷰)는 그 DDL 원본으로
 *     만든다. 뷰를 지우면 인덱스도 지워지므로 원본의 인덱스를 뷰 뒤에 다시 쓴다. DB마다의 코드 없이 드라이버가 알린다.
 *     다른 종류 DB로는 옮길 수 없다는 주석을 남긴다.</li>
 *     <li>정의가 같고 인덱스만 다른 뷰({@code DBSView.getViewIndexes}, 비교의 INDEX 자식)는 뷰를 두고 바뀐 인덱스만 지우고 만든다
 *     ({@link #changeViewIndexes}). 클러스터형 인덱스가 있는 뷰는 SQL Server 규칙을 따른다: 클러스터형 인덱스가 먼저 있어야 다른 인덱스를
 *     만들고, 그것을 지우면 다른 인덱스도 지워지며, 뷰에 하나뿐이다. 그래서 대상의 클러스터형 인덱스를 지우면 남을 다른 인덱스를 먼저 지우고
 *     새 클러스터형 인덱스 뒤에 다시 만든다(바뀌지 않는 것은 대상의 정의로).</li>
 *     <li>키의 {@code CONSTRAINT <이름>}은 같은 종류 DB에서, 원본 테이블의 DDL(View DDL과 같은 정의)이 그 이름으로 키를 선언할 때만 쓴다
 *     ({@code CONSTRAINT <이름>}, MySQL의 {@code UNIQUE KEY <이름>}).
 *     카탈로그가 알려 주는 이름이 늘 되돌려 줄 수 있는 이름은 아니다: MySQL 계열은 모든 기본 키를 {@code PRIMARY}라고 알려 주지만
 *     그 이름을 받지 않고(MariaDB 1280), Oracle은 이름 없는 제약 조건에 {@code SYS_C…}를 붙인다. 두 DB의 DDL은 이 이름을 쓰지 않으므로
 *     대상 DB가 이름 없는 키처럼 이름을 붙인다. 이름 규칙을 DB마다 코드에 적지 않고 DB(드라이버)의 DDL에 맡긴다.</li>
 *     <li>순서: 지우기(외래 키 → 뷰·루틴·트리거 → 다른 인덱스 위의 인덱스 → 인덱스 → 기본 키·UNIQUE → 열 → 테이블 → 시퀀스) 다음
 *     만들기(시퀀스 → 테이블 → 열 → 테이블의 클러스터형 인덱스·키 → 기본 키·UNIQUE → 자동 생성 → 인덱스 → 다른 인덱스 위의 인덱스 → 외래 키 →
 *     뷰·루틴·트리거 → 설명). 의존하는 것을 먼저 지우고, 가리킬 것을 먼저 만든다. 클러스터형 인덱스(클러스터형 키({@link #getKeyPhase})도)가
 *     다른 키·인덱스보다 앞인 것은 SQL Server가 뒤에 만든 클러스터형 인덱스에 맞춰 그 테이블의 비클러스터형 인덱스(키의 인덱스도)를 다시 만들기
 *     때문이다. 다른 인덱스 위에 만들어지는 인덱스({@code DBSTableIndex.getBaseIndex}: SQL Server 보조 XML 인덱스)는 그 인덱스가 먼저 있어야
 *     하고(6333), 그 인덱스를 지우면 함께 지워진다(뒤의 DROP이 3701로 실패). 비교 번들은 드라이버를 모르므로 모델이 그 의존을 알린다.
 *     다른 키·인덱스의 순서는 그대로다.</li>
 *     <li>외래 키가 기대는 것({@link #addDependentForeignKeys}): 스크립트가 지우거나 다시 만드는 키·인덱스와 지우는 테이블을 참조하는 대상의 외래 키,
 *     지우거나 형식을 바꾸는 열에 걸린 외래 키(양 끝)는 첫 단계에서 지우고 외래 키 단계에서 다시 만든다. 서버가 그 아래의 키·테이블·열을 지우거나
 *     바꾸지 않고(SQL Server 3725·3723·3726·5074, PostgreSQL, MariaDB 1553·1451·1832·1833), 스크립트는 {@code CASCADE}를 쓰지 않기 때문이다.
 *     외래 키 자신의 항목이 골라져 있으면 그 항목이 하고, 다시 만들 때는 원본에 있으면 원본의 정의, 없으면 대상 자신의 정의를 쓴다.
 *     비교하는 스키마 밖 테이블의 외래 키도 같다(참조되는 테이블로 찾는다). 기대는 것이 아주 지워지면 주석을 남기고 다시 만들지 않는다.
 *     키나 인덱스의 앞 열만 가리키는 외래 키(MySQL·MariaDB: 참조 열이 참조 테이블의 어느 기본 키·UNIQUE와도 같지 않음)는 그 열로 시작하는
 *     키·인덱스에 기댄다. 서버가 참조 열로 시작하는 인덱스를 요구하기 때문이다(1553).</li>
 *     <li>외래 키의 참조 열은 드라이버가 알려 주는 참조 키의 열이 아니라 외래 키 자신의 열마다의 참조 열이다
 *     ({@link SchemaComparer#getReferencedColumnNames}). MySQL·MariaDB에서 {@code c1(a) → p1(a)}의 참조 키는 {@code p1}의 기본 키
 *     {@code (a, b)}다.</li>
 *     <li>새 테이블이 놓이는 곳: 같은 종류 DB에서는 원본 테이블을 {@code SQLTableManager.OPTION_STORAGE_SOURCE}로 대상 관리자에 넘겨, 관리자가
 *     원본이 놓인 곳(SQL Server 파티션 구성표와 분할 열, 파일 그룹, {@code TEXTIMAGE_ON})에 만든다. 이름은 데이터베이스의 것이라 대상 DB에 같은
 *     이름이 있어야 한다. 파티션 함수·구성표·파일 그룹은 만들지 않는다(없으면 서버가 그 이름으로 거부한다, 1921).</li>
 *     <li>열의 정렬 규칙({@link DBSAttributeCollation}: MySQL·MariaDB는 문자 집합까지, SQL Server): 같은 종류 DB의 새 열에 원본의 것을 넣는다.
 *     대상의 기본값을 말해 주는 드라이버(SQL Server)에서는 그것과 다를 때만 쓴다. 대상에 없으면 드라이버가 고른 것과 원본의 이름을 주석으로
 *     남긴다. 이미 있는 열은 MySQL·MariaDB만 바꾼다. SQL Server는 열에 걸린 제약 조건과 인덱스가 바꾸기를 막아 주석만 남긴다.
 *     다른 종류 DB에서는 이름이 통하지 않아 대상의 기본값을 쓰고 테이블마다 주석 하나를 남긴다.</li>
 *     <li>다른 종류 DB의 기본값은 리터럴(숫자, 문자열)만 옮긴다. 함수식({@code now()} 등)은 대상 DB에 없을 수 있어 주석을 남긴다.</li>
 *     <li>설명({@link #changeDescription}): 대상 객체의 설명 속성({@link SchemaComparer#DESCRIPTION_PROPERTIES})을 같은 방법으로 원본 값(없으면
 *     빈 값)으로 바꿔 관리자가 DB의 문장을 쓰게 한다(SQL Server {@code sp_add/update/dropextendedproperty}, PostgreSQL·Oracle
 *     {@code COMMENT ON}, MySQL {@code ALTER TABLE … COMMENT}·{@code MODIFY COLUMN … COMMENT}). 설명만 다르면 객체를 그대로 두고 설명만 바꾼다
 *     (키·인덱스도 지우고 만들지 않는다). 열은 다른 변경과 같은 명령에, 나머지는 모든 바꾸기 뒤의 마지막 단계에 쓴다. 그 자리에서 바뀐
 *     뷰·루틴·트리거는 대상의 설명을 지니므로 바꾸기 뒤에 설명을 쓴다. 바꾸는 글이 원본 설명을 이미 쓰면(Oracle 뷰 DDL의 {@code COMMENT ON},
 *     MySQL 루틴의 {@code COMMENT}) 다시 쓰지 않는다. 지우고 다시 만드는 객체는 그 관리자가 지운 객체의 상태(SQL Server는 설명이 있는지
 *     물어 add·update를 고름)로 문장을 쓰므로 설명을 쓰지 않고 주석을 남긴다. 드라이버가 바꿀 수 없는 설명(SQL Server 인덱스·트리거·키,
 *     PostgreSQL 인덱스)도 주석을 남긴다.</li>
 * </ul>
 * 스크립트는 실행하지 않는다. 화면은 쿼리 창에 열어 사용자가 검토하고 실행한다. 작업 스레드에서 부른다(DB를 읽는다).
 * 스크립트 전체가 대상 DB/스키마에서 돌고 그곳에 남으므로(글이 대상으로 옮겨 가는 문장으로 시작하고, 창도 그곳에서 돎) 관리자의 동작은
 * {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}로 만든다: 관리자가 끝에 붙이는 "실행 문맥의 기본 DB/스키마로 돌아가기"가 글 가운데에 있으면
 * 그 뒤의 문장이 다른 곳에서 돈다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-12-02 관리자의 동작을 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}로 만듦. SQL Server에서 지우기 뒤의 {@code USE <기본 DB>}가
 *   창의 세션을 옮겨 그 뒤의 만들기가 기본 DB에서 돌았다 (docs/chromite/schema-compare.md "SQL Server: 지우기 뒤의 USE")
 * - 2026-12-05 키 이름은 원본 테이블의 DDL이 선언할 때만 옮김. MariaDB에서 {@code ADD CONSTRAINT `PRIMARY` PRIMARY KEY}가 1280으로 실패해
 *   스크립트가 멈췄다 (docs/chromite/schema-compare.md "키 이름")
 * - 2026-12-06 UNIQUE 제약 조건과 열의 자동 생성(AUTO_INCREMENT, IDENTITY)을 만들고 바꿈. 전에는 새 테이블에서 둘 다 빠졌다
 *   (docs/chromite/schema-compare.md "자동 생성과 UNIQUE")
 * - 2026-12-06 새 열의 자동 생성 값이 "없음"이면 속성을 정할 수 있는지 보기 전에 끝냄. PostgreSQL identity를 정수 형식에서만 정하게 되자
 *   serial 열(serial4)에 "직접 설정하세요" 주석이 잘못 붙었다. Oracle도 IDENTITY를 새 열에서만 정한다는 설명 (앱 변경 #285)
 * - 2026-12-11 같은 종류 DB의 새 열에 IDENTITY 시작값·증가값을 넣음. 전에는 원본 {@code IDENTITY(5,2)}가 {@code IDENTITY(1,1)}로 만들어졌다.
 *   이미 있는 열의 자동 생성 주석을 열 단계에 두던 이유(SQL Server에서 뒤의 {@code CREATE VIEW}와 한 배치가 됨)는 스크립트 글이 주석을 따로
 *   배치로 나누게 되어 없어졌다 (앱 변경 #281, docs/chromite/schema-compare.md "SQL Server: 주석과 모듈의 배치", "SQL Server IDENTITY 시작값·증가값")
 * - 2026-12-20 사용자 정의 형식을 스키마까지(원본 스키마는 대상 이름으로 바꿔) 대상에서 찾아 쓰고, 없으면 열·테이블을 빼고 주석을 남김.
 *   전에는 SQL Server의 {@code dbo.code}(nvarchar(10)) 열이 {@code varchar(10)}으로, PostgreSQL {@code s1} → {@code s2}의 새 열이
 *   {@code s1}의 도메인으로 쓰였고, 대상에 없는 PostgreSQL 형식은 스크립트 만들기를 멈췄다 (결함 548, docs/chromite/schema-compare.md
 *   "사용자 정의 형식")
 * - 2026-12-20 시퀀스 바꾸기를 대상 드라이버의 관리자로 만듦(증가값·최솟값·최댓값 밖의 옵션도). 전에는 표준 {@code ALTER SEQUENCE}에
 *   증가값·최솟값·최댓값만 써서 캐시·순환·순서와 Oracle {@code KEEP}·{@code SCALE}·{@code SESSION}이 원본과 다르게 남았다 (결함 559,
 *   docs/chromite/schema-compare.md "시퀀스 옵션")
 * - 2026-12-20 시퀀스·루틴이 쓰는 사용자 정의 형식이 대상에 없으면 그 객체를 빼고 주석을 남김. 전에는 정의를 그대로 써 SQL Server
 *   스크립트가 {@code CREATE SEQUENCE … AS t.only_src}에서 243으로 멈추고, 바꾸는 루틴은 대상의 것을 지운 뒤 만들지 못했다
 *   (결함 570, docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 시퀀스의 형식을 맞춤: PostgreSQL은 {@code ALTER SEQUENCE … AS}(원본의 최솟값·최댓값을 같은 문장에), 다른 DB는 주석.
 *   전에는 형식을 비교하지 않았고, PostgreSQL에서 형식 때문에 다른 최댓값을 따로 쓴 {@code ALTER SEQUENCE … MAXVALUE}가 대상 형식의 범위를
 *   넘어 실패했다 (결함 573, docs/chromite/schema-compare.md "시퀀스 형식")
 * - 2026-12-20 인덱스를 뒤에 쓰는 뷰(SQL Server 인덱스된 뷰)를 그 DDL 원본으로 만듦. 전에는 바꾸는 뷰를 지우고 인덱스 없이 만들어
 *   대상의 인덱스를 알리지 않고 잃었고, 새 뷰도 인덱스 없이 만들어 {@code NOEXPAND}로 읽는 뷰가 8171로 실패했다
 *   (결함 599, docs/chromite/schema-compare.md "인덱스된 뷰")
 * - 2026-12-20 바뀐 뷰를 드라이버의 그 자리에서 바꾸는 글로 바꿈(SQL Server {@code ALTER VIEW}, PostgreSQL {@code CREATE OR REPLACE VIEW}).
 *   전에는 늘 지우고 다시 만들어 SQL Server 뷰의 {@code INSTEAD OF} 트리거와 권한, PostgreSQL 뷰의 권한·주석·규칙을 알리지 않고 잃었고,
 *   PostgreSQL에서는 그 뷰를 읽는 뷰가 있으면 DROP이 실패했다 (결함 601, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-20 뷰 아래의 테이블을 바꿀 수 있는 방언({@code SQLDialect.isTableChangeUnderViewAllowed}, Oracle)에서는 스크립트가 읽는 테이블을
 *   바꾸는 뷰도 그 자리에서 바꿈. 전에는 Oracle에서도 지우고 다시 만들어 대상에만 있던 권한을 알리지 않고 잃었다
 *   (결함 604, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-20 정의가 같은 뷰의 바뀐 인덱스만 지우고 만듦({@link #changeViewIndexes}). 전에는 뷰의 인덱스를 비교하지 않아 인덱스만 다른
 *   SQL Server 인덱스된 뷰가 스크립트에 들어가지 않았다 (작업 606, docs/chromite/schema-compare.md "뷰의 인덱스")
 * - 2026-12-20 테이블의 클러스터형 인덱스를 다른 인덱스보다 먼저 만듦({@link #addTableIndex}). 전에는 이름 순이라 이름이 앞서는 비클러스터형
 *   인덱스가 힙에 만들어진 뒤 클러스터형 인덱스를 만들 때 다시 만들어졌다 (결함 610, docs/chromite/schema-compare.md "인덱스의 순서")
 * - 2026-12-20 설명(주석)의 차이를 대상 관리자로 설정·삭제함({@link #changeDescription}). 전에는 설명을 비교하지 않아 스크립트가 옮기지
 *   않았다 (작업 607, docs/chromite/schema-compare.md "설명")
 * - 2026-12-20 같은 종류 DB에서 SQL Server 키를 원본 드라이버의 선언으로 쓰고({@link #getKeyDeclaration}), 클러스터형 키를 다른 키·인덱스보다
 *   먼저 만듦({@link #getKeyPhase}). 전에는 표준 SQL로 써서 {@code CLUSTERED}·{@code NONCLUSTERED}, 열의 {@code DESC}, 키의 {@code ON}을
 *   잃었다: 비클러스터형 기본 키와 다른 클러스터형 인덱스가 있는 테이블은 1902로 멈추고, 클러스터형 UNIQUE는 비클러스터형으로, 힙의 비클러스터형
 *   기본 키는 클러스터형으로 만들어졌다 (결함 613, docs/chromite/schema-compare.md "키의 클러스터형")
 * - 2026-12-20 같은 종류 DB의 새 테이블을 원본이 놓인 곳에 만듦({@code SQLTableManager.OPTION_STORAGE_SOURCE}), 다른 인덱스 위의 인덱스를 그
 *   인덱스 뒤에 만들고 앞에 지움({@link #addTableIndex}, {@link #dropDependentIndexes}). 전에는 SQL Server의 파티션된 테이블이 파티션 없이
 *   만들어져 파티션 정렬된 클러스터형 columnstore 인덱스가 35316으로 실패하고, 이름이 기본 XML 인덱스보다 앞서는 보조 XML 인덱스가 6333으로,
 *   대상의 기본 XML 인덱스 뒤에 지운 보조 XML 인덱스가 3701로 실패했다 (결함 614, docs/chromite/schema-compare.md "새 테이블이 놓이는 곳",
 *   "인덱스의 순서")
 * - 2026-12-20 스크립트가 지우거나 바꾸는 키·인덱스·테이블·열에 기대는 대상의 외래 키를 먼저 지우고 키 뒤에 다시 만듦
 *   ({@link #addDependentForeignKeys}). 전에는 다른 테이블이 참조하는 기본 키·UNIQUE를 바꾸면 SQL Server가 3725, PostgreSQL이 "other objects
 *   depend on it", MariaDB가 1553으로 키 지우기에서 멈췄다 (결함 616, docs/chromite/schema-compare.md "참조되는 키의 외래 키")
 * - 2026-12-20 원본의 외래 키를 외래 키 자신의 참조 열로 만들고, 키·인덱스의 앞 열만 가리키는 외래 키가 그 열로 시작하는 키·인덱스에 기댐
 *   ({@link #isPartialReference}). 전에는 MySQL·MariaDB의 {@code c1(a) → p1(a)}를 참조 키의 열로 {@code REFERENCES p1 (a, b)}라고 써
 *   실패했고(1239·6125), 그 외래 키가 기대는 UNIQUE가 아닌 인덱스를 지우는 스크립트가 1553으로 멈췄다
 *   (결함 618, docs/chromite/schema-compare.md "외래 키의 참조 열")
 * - 2026-12-26 ALTER TABLE로 키를 더할 수 없는 대상(SQLite 등)에서 새 테이블의 키와 외래 키를 CREATE TABLE 안에 넣고({@link #finishNewTables}),
 *   있는 테이블에서 할 수 없는 변경은 주석으로 씀. 전에는 언제나 {@code ALTER TABLE … ADD}를 써서 SQLite가 구문 오류로 거절했다
 *   (결함 731, docs/chromite/schema-compare.md "ALTER TABLE이 없는 대상의 키")
 * - 2026-12-26 스크립트를 만들 때 지우고 만드는 객체를 모델 캐시와 탐색기에 반영하지 않음. 그 사이 새로 고침이 있으면 다음 비교에 같은
 *   테이블이 두 번 나와 {@code DROP TABLE}이 두 번 쓰였다(작업 744, docs/chromite/schema-compare.md "모델을 바꾸지 않는 스크립트 만들기")
 * - 2026-12-27 MySQL·MariaDB의 생성 열을 새로 만들 때 종류와 식을 옮김. 전에는 보통 열로 만들었다
 *   (작업 845, docs/chromite/mysql-generated-columns.md)
 * - 2026-12-27 열의 문자 집합과 정렬 규칙을 옮김({@link #defineCollation}, {@link #changeCollation}). 전에는 알리지 않고 대상의 기본값으로 만들어,
 *   SQL Server에서는 한글이 오류 없이 {@code ?}로 저장되었다 (작업 881, docs/chromite/schema-compare.md "열의 문자 집합과 정렬 규칙")
 * - 2026-12-28 새 열을 만들 때 원본의 열을 관리자에게 줌({@code SQLTableColumnManager.OPTION_SOURCE_COLUMN}): SQLite의 형식 없는 열
 *   (작업 960, docs/chromite/sqlite-untyped-columns.md)
 * - 2026-12-28 SQLite 사이에서 새 열도 원본 테이블을 관리자에게 주고({@code SQLTableManager.OPTION_STORAGE_SOURCE}), 저장된 정의로 옮겨진 자동 생성에
 *   "직접 설정하세요" 주석을 쓰지 않음 (작업 960, docs/chromite/schema-compare.md "SQLite의 저장된 정의")
 * - 2026-12-28 CHECK, 테이블 옵션, 생성 식의 차이는 주석으로만 씀: SQLite의 ALTER TABLE로 바꾸지 않는다 (작업 960,
 *   docs/chromite/schema-compare.md "SQLite에서 알리기만 하는 차이")
 * - 2026-12-28 대상에서 가상 테이블의 내부 테이블이 쓰는 이름의 테이블은 주석만 씀: 비교가 내부 테이블을 빼므로 원본에만 있는 것으로 나온다
 *   (작업 1031, docs/chromite/schema-compare.md "SQLite 가상 테이블의 내부 테이블")
 * - 2026-12-28 다른 종류의 DB에는 조건이나 식이 있는 인덱스를 만들지 않고 주석을 씀, 만들 수 없는 인덱스로 바꿀 때 대상의 인덱스를 지우지 않음
 *   (작업 1029, docs/chromite/schema-compare.md "인덱스의 조건")
 * - 2026-12-28 다른 종류의 DB의 생성 열은 보통 열로 만들고 원본의 식을 주석으로 씀: SQLite와 PostgreSQL의 생성 열이 대상에서 IDENTITY나
 *   AUTO_INCREMENT가 되었고, 다른 DB의 것은 말없이 보통 열이 되었다 (작업 1030, docs/chromite/schema-compare.md "생성 열과 다른 종류의 DB")
 * - 2026-12-28 다른 종류의 DB에 기본 키 열을 NOT NULL로 쓰고, NULL을 받던 SQLite 키 열이면 주석을 씀: NULL인 키 열은 대상이 거절했다
 *   (작업 1044, docs/chromite/schema-compare.md "SQLite의 NULL을 받는 키 열")
 * - 2026-12-28 다른 종류의 DB가 갖지 못하는 외래 키 규칙은 NO ACTION으로 만들고, 뜻이 달라지면 주석을 씀: 서버가 외래 키를 거절했다
 *   (작업 1048, docs/chromite/schema-compare.md "대상에 없는 외래 키 규칙")
 * - 2026-12-28 다른 종류의 DB로 가는 인덱스에서 포함 열을 키 열로 쓰지 않음: 유니크 인덱스가 원본이 거절하는 행을 받았다 (작업 1053,
 *   docs/chromite/schema-compare.md "인덱스의 포함 열")
 * - 2026-12-28 다른 종류의 DB가 인덱스를 만들 수 없는 형식({@link #TYPES_NOT_INDEXABLE})의 키와 인덱스는 만들지 않고 주석을 씀. 키가 없는 열에는
 *   MySQL의 AUTO_INCREMENT도 쓰지 않음: 서버가 거절했다 (작업 1040, docs/chromite/schema-compare.md "인덱스를 만들 수 없는 형식")
 * - 2026-12-28 SQL Server에서 인덱스가 쓰는 열은 인덱스를 지우고 바꾼 뒤 다시 만듦({@link #planColumnChanges}). 그대로 다시 만들 수 없는 인덱스나
 *   서버가 변경을 거절하는 다른 이유가 있으면 열을 바꾸지 않고 주석을 씀: ALTER COLUMN이 5074로 실패했다 (작업 1040, docs/chromite/schema-compare.md "인덱스가 있는 열 바꾸기")
 * - 2026-12-28 필터가 가려 비교하지 않은 테이블을 참조하는 새 외래 키는 만들지 않고 주석을 씀 (작업 1073, docs/chromite/schema-compare.md
 *   "읽지 못한 것과 없는 것")
 * - 2026-12-28 MariaDB의 식 기본값을 MySQL에 괄호로 감싸 씀({@link #getMySQLDefault}): MySQL은 괄호가 없으면 거절한다 (작업 1138,
 *   docs/chromite/schema-compare.md "MySQL과 MariaDB의 기본값")
 * - 2026-12-28 다른 종류의 DB와 비교해 바꾸는 열의 길이와 자릿수를 새 열처럼 드라이버가 형식의 글에서 읽음. 원본 열의 종류로 골라
 *   {@code nvarchar(24)}가 될 열이 {@code nvarchar(21)}로 쓰였다 (작업 903, docs/chromite/schema-compare.md "바꾸는 열의 크기")
 * - 2026-12-28 다른 종류의 DB와 비교해 글로 바꾸는 열의 저장된 값을 서버가 말없이 바꾸면 열을 바꾸지 않고 주석을 씀({@link #keepStoredValues}):
 *   SQL Server가 실수 123456789를 1.23457e+008로 썼다 (작업 903, docs/chromite/schema-compare.md "저장된 값이 바뀌는 열")
 * - 2026-12-28 MySQL과 MariaDB 열의 ON UPDATE를 새 열과 바꾸는 열에 씀({@link #setOnUpdate}). 다른 종류의 DB로 가면 주석을 씀 (작업 1140,
 *   docs/chromite/schema-compare.md "MySQL과 MariaDB의 ON UPDATE")
 * - 2026-12-29 다른 종류의 DB로 옮길 때 기본값 NULL에 "복사하지 않았다"는 주석을 쓰지 않고, 대상에만 있는 기본값을 지움 (작업 1144,
 *   docs/chromite/schema-compare.md "기본값 NULL")
 * - 2026-12-29 새 테이블과 새 열에 원본의 설명을 씀({@link #describeNew}). 그 밖의 새 개체는 설명 없이 만들어진다고 주석을 씀({@link #noteDescription}):
 *   말없이 빠져 두 번째 비교에서야 나왔다 (작업 1145, docs/chromite/schema-compare.md "새 개체의 설명")
 * - 2026-12-29 MySQL과 MariaDB 열의 INVISIBLE을 새 열과 바꾸는 열에 씀({@link #setInvisible}). 다른 종류의 DB로 가면 주석을 씀 (작업 1145,
 *   docs/chromite/schema-compare.md "MySQL과 MariaDB의 INVISIBLE 열")
 * - 2026-12-29 MariaDB의 JSON 열을 JSON으로 만들고, 대상의 JSON 열이 다른 형식이 되면 JSON의 CHECK를 뺌({@link #dropJsonCheck}) (작업 1147,
 *   docs/chromite/schema-compare.md "MariaDB의 JSON 열")
 * - 2026-12-29 읽지 못한 외래 키는 문장 대신 주석({@link SchemaCompareItem#isUnread}) (작업 1146, docs/chromite/schema-compare.md
 *   "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2026-12-29 새 테이블과 새 열이 받지 않는 CHECK를 주석으로 알림({@link #noteChecks}): 말없이 빠졌다 (작업 1154,
 *   docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-29 Oracle, MySQL, MariaDB가 언제나 거절하는 형식 변경은 문장 대신 주석({@link RefusedTypeChange}) (작업 1057,
 *   docs/chromite/schema-compare.md "언제나 거부되는 형식 변경")
 * - 2026-12-29 SQL Server 열의 SPARSE, MASKED, ROWGUIDCOL, COLUMN_SET, XML 스키마 컬렉션을 새 열과 바꾸는 열에 씀({@link #changeAttributes}).
 *   대상만 가리는 열은 그대로 두고, 가리지 못하는 다른 종류의 DB에는 주석을 씀 (작업 1076, docs/chromite/schema-compare.md "SQL Server 열의 성질")
 * - 2026-12-29 읽지 못한 열·키·인덱스가 있는 테이블: 비교할 수 없는 것은 문장 대신 주석, 열을 읽지 못한 새 테이블은 만들지 않음 (작업 1083,
 *   docs/chromite/unread-table-parts.md)
 * - 2026-12-29 SQL Server 시스템 버전 관리 테이블을 기간과 이력까지 만듦({@link #addSystemVersioning}). 있는 테이블의 것은 주석으로만 알림 (작업 1212,
 *   docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
 * - 2026-12-29 대상에 열 암호화 키가 없으면 암호화한 열을 만들지 않음({@link #getMissingEncryptionKey}) (작업 1212,
 *   docs/chromite/mssql-schema-ddl.md "암호화한 열")
 * - 2026-12-29 저장된 값이 바뀌는 열을 볼 때 도메인을 바탕 형식으로 봄({@link #keepStoredValues}) (작업 903, docs/chromite/swing-data-transfer.md
 *   "도메인과 uuid")
 * - 2026-12-29 서버가 읽기를 거절한 객체와 설명: 문장 대신 이유를 쓴 주석 (작업 1083, 같은 문서)
 * - 2026-12-29 매개변수 형식을 읽지 못한 이름의 루틴은 문장 대신 주석 (작업 1187, docs/chromite/postgresql-unlisted-types.md)
 * - 2026-12-29 새 열에 원본의 자릿수를 옮기는 규칙을 데이터 옮기기와 함께 씀({@link DBStructUtils#copyDigits}) (작업 914)
 * - 2026-12-29 SQL Server 인덱스의 옵션을 제자리에서 바꾸고({@link #changeIndexOptions}), 다시 만들어야 하는 것과 대상 서버가 모르는 것은 주석을 씀
 *   (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 BIGINT가 된 식별 열의 원본 형식이 더 큰 값을 담을 수 있으면 주석을 씀 (작업 1058, docs/chromite/schema-compare.md
 *   "소수 형식의 식별 열")
 * - 2026-12-29 같은 제품의 새 생성 열에 식과 종류를 옮기고({@link DBSAttributeGenerated#setGeneration}) 다른 열을 바꾼 뒤에 더함. 있는 열은 식이 달라도 바꾸지
 *   않고 주석만 씀({@link #keepGeneratedColumns}) (작업 853, docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-29 다른 종류의 DB에 만드는 인덱스의 이름을 {@link SchemaIndexNames}로 정함. 원본에서 테이블마다 같은 이름이면 대상 서버가 거절했다 (작업 1059,
 *   docs/chromite/schema-compare.md "다른 종류의 DB의 인덱스 이름")
 * - 2026-12-29 SQL Server의 메모리 최적화 테이블을 원본의 CREATE TABLE로 만듦({@link #createInMemory}). 말없이 디스크에 놓는 보통 테이블이 되었다
 *   (작업 1270, docs/chromite/schema-compare.md "메모리 최적화 테이블")
 * - 2026-12-29 메모리 최적화 테이블의 키가 원본의 설명 없이 만들어진다고 주석을 쓰고, 주석의 인덱스 이름에 테이블을 넣음({@link #getNoteName})
 *   (작업 1289, 같은 절)
 * - 2026-12-29 같은 종류의 DB의 CHECK를 만들고 바꾸고 지움({@link #addCheck}, {@link #changeCheck}). 새 조건을 서버가 거절해도 옛 CHECK가 남게
 *   한 문장으로, 또는 더한 뒤에 지움 (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-29 SQL Server의 CHECK도 그렇게 함. 꺼진 것은 만든 뒤에 끄고({@link #addDisabling}), 메모리 최적화 테이블의 것은 주석으로 남김
 *   (작업 1154, 같은 문서의 "SQL Server의 CHECK")
 * - 2026-12-29 MariaDB의 열에 붙은 CHECK는 열을 고치는 문장으로 만들고 바꾸고 지움({@link #setColumnCheck}): ALTER TABLE에 그것만 바꾸는 말이 없다
 *   (작업 1154, 같은 문서의 "MariaDB의 열에 붙은 CHECK")
 * - 2026-12-29 로그인이 원본 테이블의 CHECK를 볼 수 없으면 새 테이블에 주석을 씀({@link #noteChecks}) (작업 1154, 같은 문서의
 *   "SQL Server의 CHECK")
 * - 2026-12-29 H2가 지은 이름의 키와 인덱스는 이름 없이 만듦({@link #isDeclaredName}): 대상에 그 이름이 있으면 스크립트가 멈췄다 (작업 1300,
 *   docs/chromite/schema-compare.md "H2가 지은 이름")
 * - 2026-12-29 대상 세션이 NO_BACKSLASH_ESCAPES면 역슬래시가 든 CHECK를 쓰지 않고 주석을 남김({@link #isBackslashMisread}): 서버가 다른 조건으로
 *   만들었다 (작업 1307, docs/chromite/schema-compare.md)
 * - 2026-12-29 관리자의 동작을 {@link DBPScriptObject#OPTION_STATEMENTS_COMMIT}으로 만듦: SQL Server에서 실패한 열 바꾸기가 열의 기본값을 잃게
 *   했다 (작업 1074, docs/chromite/schema-compare.md "SQL Server 기본값 제약 조건")
 * - 2026-12-30 정의에서 문자열과 이름 안의 공백, 줄 주석의 끝을 무시하지 않음({@link DefinitionText}): 하는 일이 다른 정의가 같다고 나왔다 (작업 1345,
 *   docs/chromite/schema-compare.md "정의의 공백")
 * - 2026-12-30 정의는 원본의 줄바꿈 그대로 두고, 드라이버가 만든 문장은 값 밖의 줄바꿈만 LF로 씀({@link #collect}) (작업 1357, 같은 문서 "줄바꿈")
 * - 2026-12-30 SQL Server가 보여 주지 않는 기본값은 새 열에 주석을 쓰고, 식을 볼 수 없는 계산 열은 보통 열로 만들지 않음({@link #noteHiddenComputed},
 *   {@link #keepHiddenDefaults}) (작업 1368, 같은 문서 "SQL Server의 숨은 기본값과 식")
 * - 2027-01-02 새 열과 바꾸는 열에 Oracle의 DEFAULT ON NULL을 정함 (작업 1385, 같은 문서 "Oracle의 DEFAULT ON NULL")
 * - 2027-01-02 행 보안과 정책을 씀({@link #writePolicies}). 스크립트가 중간에 멈춰도 원본보다 많은 행이 보이지 않는 순서다 (작업 1399,
 *   같은 문서 "PostgreSQL의 행 보안")
 * - 2027-01-02 SQL Server와 Oracle의 보안 정책은 쓰지 않고 주석으로 알림({@link #changeSecurityPolicies}) (작업 1400, docs/chromite/schema-compare.md
 *   "SQL Server와 Oracle의 보안 정책")
 * - 2027-01-02 대상이 모르는 Oracle의 DEFAULT ON NULL은 쓰지 않고 주석으로 알림({@link #resolveDefaultOnNull}) (작업 1398, 같은 문서
 *   "Oracle의 DEFAULT ON NULL")
 * - 2027-01-02 다른 제품에 만드는 rowversion 열에 주석을 씀({@link #isServerWritten}) (작업 1046, 같은 문서 "rowversion과 다른 종류의 DB")
 * - 2027-01-02 IDENTITY가 없는 서버의 열과, IDENTITY의 ON NULL을 받지 못하는 다른 제품의 열에 주석을 씀({@link #noteNotGenerated},
 *   {@link #isIdentityOnNull}) (작업 1428·1429, 같은 문서 "대상이 모르는 IDENTITY")
 * - 2027-01-02 Oracle의 기본 키를 지우면 잃는 NOT NULL을 다시 걸고({@link #restoreNotNull}), 꺼진 NOT NULL은 지운 뒤 검({@link #dropDisabledNotNull})
 *   (작업 1441, 같은 문서 "Oracle의 기본 키와 NOT NULL")
 * - 2027-01-02 드라이버가 바꾸지 못하는 NOT NULL과 기본값을 H2에서는 문장으로, 다른 대상에서는 주석으로 씀({@link #changeClause})
 *   (작업 1465, 같은 문서 "드라이버가 바꾸지 못하는 NOT NULL과 기본값")
 * - 2027-01-02 지우고 다시 만드는 키, CHECK, 외래 키, 인덱스에 설명을 씀({@link #describeRemade}). 양쪽의 설명이 같으면 말없이 없어졌다
 *   (작업 1484, 같은 문서 "다시 만드는 개체의 설명")
 */
public final class SchemaScriptGenerator {

    private static final Log log = Log.getLog(SchemaScriptGenerator.class);

    private static final String PROP_FULL_TYPE_NAME = "fullTypeName"; //$NON-NLS-1$
    private static final String PROP_DATA_TYPE = "dataType"; //$NON-NLS-1$
    private static final String PROP_TYPE_NAME = "typeName"; //$NON-NLS-1$
    private static final String PROP_MAX_LENGTH = "maxLength"; //$NON-NLS-1$
    private static final String PROP_PRECISION = "precision"; //$NON-NLS-1$
    private static final String PROP_SCALE = "scale"; //$NON-NLS-1$
    private static final String PROP_REQUIRED = "required"; //$NON-NLS-1$
    // The collation of a MySQL column (an object), which its MODIFY COLUMN writes with the character set
    private static final String PROP_COLLATION = "collation"; //$NON-NLS-1$
    private static final String PROP_CHARSET = "charset"; //$NON-NLS-1$
    // The character sets of MySQL and MariaDB that have every character of the others
    private static final Set<String> FULL_CHARSETS = Set.of("utf8mb4", "utf16", "utf16le", "utf32", "gb18030"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
    // The collation of a SQL Server column (its name)
    private static final String PROP_COLLATION_NAME = "collationName"; //$NON-NLS-1$
    private static final String PROP_DEFAULT_VALUE = "defaultValue"; //$NON-NLS-1$
    // Anything else after DEFAULT needs parentheses on MySQL. NULL and a number, a text, bits or bytes
    private static final Pattern MYSQL_LITERAL = Pattern.compile(
        "NULL|[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:E[+-]?\\d+)?|[BXN]?'[^'\\\\]*+(?:(?:\\\\.|'')[^'\\\\]*+)*+'|0X[0-9A-F]+|0B[01]+", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern MYSQL_NOW = Pattern.compile("CURRENT_TIMESTAMP(?:\\(\\d*\\))?", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern MYSQL_TYPE_OF_NOW = Pattern.compile("(?:datetime|timestamp)\\b.*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    // MySQL takes no literal but NULL as their default, and takes the same one in parentheses
    private static final Pattern MYSQL_TYPE_WITHOUT_LITERAL = Pattern.compile(
        "(?:(?:tiny|medium|long)?(?:text|blob)|json)\\b.*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final String CLAUSE_PRIMARY_KEY = "PRIMARY KEY"; //$NON-NLS-1$
    private static final String CLAUSE_UNIQUE = "UNIQUE"; //$NON-NLS-1$
    static final String DIALECT_POSTGRESQL = "postgresql"; //$NON-NLS-1$
    /**
     * The dialect whose ALTER SEQUENCE changes a sequence's type in place and keeps its current value (PostgreSQL 10+
     * {@code AS <type>}, an extension of the SQL standard). Its manager doesn't write it (the type isn't updatable there).
     */
    private static final String DIALECT_ALTER_SEQUENCE_TYPE = DIALECT_POSTGRESQL;
    /**
     * SQLite takes a foreign key to a table that is not there yet (it looks the table up when rows change), so tables that
     * reference each other can be made with their foreign keys. It never adds a NOT NULL column without a default, not even
     * to an empty table.
     */
    static final String DIALECT_SQLITE = "sqlite"; //$NON-NLS-1$
    /**
     * MySQL and MariaDB.
     */
    static final String DIALECT_MYSQL = "mysql"; //$NON-NLS-1$
    static final String DIALECT_ORACLE = "oracle"; //$NON-NLS-1$
    static final String DIALECT_SQLSERVER = "sqlserver"; //$NON-NLS-1$
    static final String DIALECT_H2 = "h2"; //$NON-NLS-1$
    /**
     * The types whose stored values a server writes with fewer digits or in another form when their column becomes text, by SQL
     * dialect, measured with ALTER statements. The dialects that aren't here refuse such changes (Oracle), can't be written
     * (H2) or weren't measured.
     */
    private static final Map<String, Set<String>> TYPES_SHORTENED_AS_TEXT = Map.of(
        DIALECT_SQLSERVER, Set.of("float", "real", "datetime", "smalldatetime", "money", "smallmoney"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        DIALECT_MYSQL, Set.of("float"), //$NON-NLS-1$
        "postgresql", Set.of("money")); //$NON-NLS-1$ //$NON-NLS-2$
    /**
     * The types of the same dialects whose bytes the server takes for characters, or writes as digits (PostgreSQL).
     */
    private static final Map<String, Set<String>> TYPES_OF_OTHER_BYTES = Map.of(
        DIALECT_SQLSERVER, Set.of("binary", "varbinary"), //$NON-NLS-1$ //$NON-NLS-2$
        DIALECT_MYSQL, Set.of("bit", "vector", "geometry", "point", "linestring", "polygon", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            "multipoint", "multilinestring", "multipolygon", "geometrycollection", "geomcollection"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        "postgresql", Set.of("bytea")); //$NON-NLS-1$ //$NON-NLS-2$
    // Their bytes stay in the text of MySQL, which reads them in the character set of the new column (isTextInUtf8)
    private static final Set<String> MYSQL_BYTE_TYPES = Set.of("binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    private static final Set<String> UTF8_CHARSETS = Set.of("utf8mb4", "utf8mb3", "utf8"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<String> TEXT_TYPES = Set.of("char", "varchar", "nchar", "nvarchar", "character", "character varying", "bpchar", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
        "text", "ntext", "tinytext", "mediumtext", "longtext"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
    private static final Set<String> BIT_STRING_TYPES = Set.of("bit", "varbit"); //$NON-NLS-1$ //$NON-NLS-2$
    /**
     * The types whose columns a database refuses in every key and index, as its servers answered, by SQL dialect. A type that
     * only a special index takes (XML, spatial) is one: the script makes ordinary indexes between database types. The
     * largest key a server takes (MySQL 3072 bytes) is not checked.
     */
    private static final Map<String, Set<String>> TYPES_NOT_INDEXABLE = Map.of(
        DIALECT_SQLSERVER, Set.of("text", "ntext", "image", "xml", "geography", "geometry"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        DIALECT_MYSQL, Set.of("tinytext", "text", "mediumtext", "longtext", "tinyblob", "blob", "mediumblob", "longblob", "json"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        DIALECT_ORACLE, Set.of("clob", "nclob", "blob", "bfile", "long", "long raw", "json", "xmltype", "sdo_geometry"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "postgresql", Set.of("json", "xml", "point", "line", "lseg", "box", "path", "polygon", "circle", "xid", "jsonpath")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
    /**
     * The end of SQL Server's types without a length: {@code nvarchar(MAX)}.
     */
    private static final String MODIFIER_MAX = "(max)"; //$NON-NLS-1$
    private static final String SUFFIX_PRIMARY_KEY = "_pk"; //$NON-NLS-1$
    private static final String SUFFIX_UNIQUE_KEY = "_uk"; //$NON-NLS-1$
    private static final String SUFFIX_FOREIGN_KEY = "_fk"; //$NON-NLS-1$
    private static final String CLAUSE_NOT_NULL = "NOT NULL"; //$NON-NLS-1$
    /**
     * SQL Server's property of a columnstore index.
     */
    private static final String PROP_COLUMN_STORE = "columnStore"; //$NON-NLS-1$
    /**
     * The length of the part of the column in a MySQL or MariaDB index.
     */
    private static final String PROP_SUB_PART = "subPart"; //$NON-NLS-1$
    private static final String INDEX_FULLTEXT = "FULLTEXT"; //$NON-NLS-1$
    private static final String CLAUSE_FOREIGN_KEY = "FOREIGN KEY"; //$NON-NLS-1$
    private static final String CLAUSE_INDEX = "INDEX"; //$NON-NLS-1$
    private static final String CLAUSE_ON_DELETE = " ON DELETE "; //$NON-NLS-1$
    private static final String CLAUSE_ON_UPDATE = " ON UPDATE "; //$NON-NLS-1$
    static final String CLAUSE_INVISIBLE = "INVISIBLE"; //$NON-NLS-1$
    private static final String CLAUSE_DEFAULT = "DEFAULT"; //$NON-NLS-1$
    private static final String CLAUSE_IDENTITY = "IDENTITY"; //$NON-NLS-1$
    private static final String CLAUSE_IDENTITY_ON_NULL = "GENERATED BY DEFAULT ON NULL AS IDENTITY"; //$NON-NLS-1$
    private static final String CLAUSE_ON_NULL = "ON NULL"; //$NON-NLS-1$
    static final String CLAUSE_CHECK = "CHECK"; //$NON-NLS-1$
    private static final String CLAUSE_NOCHECK = "NOCHECK"; //$NON-NLS-1$
    // Hidden property of the SQL Server driver's CHECK constraints
    private static final String PROP_SYSTEM_NAMED = "systemNamed"; //$NON-NLS-1$
    // Hidden property of the MySQL driver's columns: the CHECK in the definition of a MariaDB column
    private static final String PROP_CHECK_CONDITION = "checkCondition"; //$NON-NLS-1$
    // PostgreSQL knows it for a CHECK since version 18
    private static final String STATE_NOT_ENFORCED = "NOT ENFORCED"; //$NON-NLS-1$
    /**
     * The name of a CHECK until the one that it replaces is dropped, short enough for every Oracle version.
     */
    private static final String PREFIX_CHECK = "CHROMITE_CHECK_"; //$NON-NLS-1$
    /**
     * What the SQL Server driver calls the things that can keep a column from changing and that the script may drop before it.
     */
    private static final String OBSTACLE_FOREIGN_KEY = "FOREIGN KEY"; //$NON-NLS-1$
    private static final String OBSTACLE_COMPUTED_COLUMN = "COMPUTED COLUMN"; //$NON-NLS-1$
    private static final String OBSTACLE_VIEW = "VIEW"; //$NON-NLS-1$
    private static final String OBSTACLE_FUNCTION = "FUNCTION"; //$NON-NLS-1$
    private static final String OBSTACLE_MASKED = "MASKED"; //$NON-NLS-1$
    private static final String OBSTACLE_DATA_COMPRESSION = "DATA_COMPRESSION"; //$NON-NLS-1$

    private static final Pattern REPLACING_CREATE = Pattern.compile("^(\\s*--[^\\n]*\\n)*\\s*CREATE\\s+OR\\s+(REPLACE|ALTER)\\b", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE);
    /**
     * An auto-generation the target property can't take (see getAutoGenerationValue).
     */
    private static final Object NOT_WRITABLE = new Object();

    /**
     * An auto-generation value for a new column, set after the table's keys exist.
     */
    private record PendingGeneration(@NotNull DBSEntityAttribute column, @NotNull String propertyId, @NotNull Object value) {
    }

    /**
     * The statement that replaces a changed object, and whether the target's object is dropped before it (its
     * description goes with it).
     */
    private record Replacement(@NotNull String text, boolean dropped) {
    }

    /**
     * A new table of a target that takes keys in CREATE TABLE only, rendered when all of them are known
     * ({@link #finishNewTables}): its foreign keys may reference another one.
     *
     * @param columns the new columns by the source columns' names
     */
    private record NewTable(
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity table,
        @NotNull DBECommandContext context,
        @NotNull Map<String, Object> options,
        @NotNull Map<String, DBSEntityAttribute> columns,
        @NotNull List<DBEPersistAction> notes,
        @NotNull List<PendingGeneration> pending
    ) {
    }

    /**
     * What a new foreign key references: a table and its columns, whether or not the model has a key for them (a unique
     * index, a key that another new table gets).
     */
    private record ReferencedColumns(@NotNull DBSEntity table, @NotNull List<DBSEntityAttribute> columns) implements DBSEntityReferrer {
        @NotNull
        @Override
        public DBSEntity getParentObject() {
            return table;
        }

        @NotNull
        @Override
        public DBSEntityConstraintType getConstraintType() {
            return DBSEntityConstraintType.UNIQUE_KEY;
        }

        @NotNull
        @Override
        public List<? extends DBSEntityAttributeRef> getAttributeReferences(@Nullable DBRProgressMonitor monitor) {
            return columns.stream().map(column -> (DBSEntityAttributeRef) () -> column).toList();
        }

        @Nullable
        @Override
        public DBPDataSource getDataSource() {
            return table.getDataSource();
        }

        @NotNull
        @Override
        public String getName() {
            return table.getName();
        }

        @Nullable
        @Override
        public String getDescription() {
            return null;
        }

        @Override
        public boolean isPersisted() {
            return false;
        }
    }

    private final DBRProgressMonitor monitor;
    private final SchemaCompareResult result;
    private final DBPDataSource targetDataSource;
    /**
     * The target takes keys in CREATE TABLE only ({@link SQLCreateTableKeys}). Every other target's script is made the
     * standard way, with ALTER TABLE.
     */
    private final boolean keysInCreateTable;
    private final DBCExecutionContext executionContext;
    private final SchemaNameMapper names;
    private final DBERegistry registry;
    /**
     * Command contexts whose model changes are undone at the end.
     */
    private final List<DBECommandContext> contexts = new ArrayList<>();
    /**
     * The new tables not rendered yet, by source table ({@link #keysInCreateTable} only).
     */
    private final Map<DBSEntity, NewTable> newTables = new LinkedHashMap<>();
    /**
     * The foreign keys to drop by table ({@link #keysInCreateTable} only): SQLite's manager rebuilds the table without
     * them, from its stored definition, so a rebuild for each would bring the ones dropped before back.
     */
    private final Map<DBSObject, List<DBSObject>> droppedForeignKeys = new LinkedHashMap<>();

    private final List<DBEPersistAction> dropForeignKeys = new ArrayList<>();
    private final List<DBEPersistAction> dropCode = new ArrayList<>();
    /**
     * Indexes made on another index of their table ({@code DBSTableIndex.getBaseIndex}: SQL Server secondary XML indexes),
     * dropped before the other indexes and made after them: dropping the base index drops them (a later DROP fails, 3701),
     * and it must be there before them (6333).
     */
    private final List<DBEPersistAction> dropDependentIndexes = new ArrayList<>();
    private final List<DBEPersistAction> dropIndexes = new ArrayList<>();
    private final List<DBEPersistAction> dropKeys = new ArrayList<>();
    private final List<DBEPersistAction> dropColumns = new ArrayList<>();
    private final List<DBEPersistAction> dropTables = new ArrayList<>();
    private final List<DBEPersistAction> dropSequences = new ArrayList<>();
    private final List<DBEPersistAction> sequences = new ArrayList<>();
    private final List<DBEPersistAction> createTables = new ArrayList<>();
    private final List<DBEPersistAction> columns = new ArrayList<>();
    private final List<DBEPersistAction> generatedColumns = new ArrayList<>();
    private final List<DBEPersistAction> addKeys = new ArrayList<>();
    /**
     * Auto-generation set on a column after the keys: MySQL takes AUTO_INCREMENT only on a key column (1075).
     */
    private final List<DBEPersistAction> autoGeneration = new ArrayList<>();
    /**
     * Tables' clustered indexes, the clustered keys' among them, made before the other keys and indexes: SQL Server builds
     * a table's nonclustered indexes (a key's too) again when its clustered index is made after them.
     */
    private final List<DBEPersistAction> addClusteredIndexes = new ArrayList<>();
    private final List<DBEPersistAction> addIndexes = new ArrayList<>();
    private final List<DBEPersistAction> addDependentIndexes = new ArrayList<>();
    private final List<DBEPersistAction> addForeignKeys = new ArrayList<>();
    /**
     * SQL Server takes a history for a table with a primary key only, and refuses some foreign keys after it as before it.
     */
    private final List<DBEPersistAction> systemVersioning = new ArrayList<>();
    private final List<DBEPersistAction> createCode = new ArrayList<>();
    /**
     * The policies, after the functions and views that they may use. What takes rows away comes before what lets rows through, so
     * that a script that stops halfway shows no row it should hide.
     */
    private final List<DBEPersistAction> restrictivePolicies = new ArrayList<>();
    private final List<DBEPersistAction> permissivePolicies = new ArrayList<>();
    /**
     * What takes protection away at the target: row security turned off, and restrictive policies dropped.
     */
    private final List<DBEPersistAction> dropRowSecurity = new ArrayList<>();
    // Of the target's server, read when a policy is to be written
    @Nullable
    private Set<String> targetRoles;
    /**
     * Descriptions set or cleared in place, after the objects they are on are replaced.
     */
    private final List<DBEPersistAction> descriptions = new ArrayList<>();
    /**
     * Whether the source describes a new object and the target database takes no description of it: one comment for them all.
     */
    private boolean descriptionsLost;
    /**
     * Source table definitions read for key names (null when a table has none), so a table is read once.
     */
    private final Map<DBSEntity, String> tableDefinitions = new HashMap<>();
    /**
     * Whether the target has a user type, by its schema-mapped SQL name (see isTypeInTarget).
     */
    private final Map<String, Boolean> targetTypes = new HashMap<>();
    /**
     * The tables with a note that their text columns get the target's default collation.
     */
    private final Set<DBSEntity> tablesOfDefaultCollation = Collections.newSetFromMap(new IdentityHashMap<>());
    /**
     * The target tables whose columns or primary key the selected items drop or change, or that they drop
     * ({@link #getTablesChanged}): a view that reads one can't stay in place while the script changes it.
     */
    private final Set<DBSObject> tablesChanged;
    /**
     * The target indexes the selected items drop that are made on another index ({@link #getDependentIndexes}).
     */
    private final Set<DBSObject> dependentIndexes;
    /**
     * A new table of the target (undone with the other changes) whose new columns look user types up, made at the first
     * lookup; null when the driver can't make one there.
     */
    @Nullable
    private DBSEntity lookupTable;
    private boolean lookupTableMade;
    /**
     * The target columns whose type the script changes, made when first asked for ({@link #getColumnsOfChangedType}).
     */
    @Nullable
    private Set<DBSObject> columnsOfChangedType;
    /**
     * The target columns whose type and nullability the script leaves as they are, with the comment that says so
     * ({@link #keepStoredValues}, {@link #planColumnChanges}), and by target table the indexes it drops and makes again around the
     * column changes, with their definitions.
     */
    private final Map<DBSObject, DBEPersistAction> keptColumns = new IdentityHashMap<>();
    // Those of them that stay for their expression (keepGeneratedColumns)
    private final Set<DBSObject> keptGeneratedColumns = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<DBSObject, Map<DBSTableIndex, String>> remadeIndexes = new IdentityHashMap<>();
    // Objects whose options the script left out for the target's server version, each with its comment already
    private final Set<DBSObject> optionsLeftOut = Collections.newSetFromMap(new IdentityHashMap<>());
    /**
     * Foreign keys of the target in the way of a change that stay, since their referenced table wasn't read.
     */
    private final Set<DBSObject> heldForeignKeys = Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * The script writes CHECK constraints ({@link SchemaComparer#isCheckScripted}).
     */
    private final boolean checksScripted;
    /**
     * The names, in lower case, that a new CHECK can't have where a name is one of the whole schema, read when first asked for
     * ({@link #isConstraintNameTaken}).
     */
    @Nullable
    private Set<String> schemaConstraintNames;
    private int lastCheckNumber;
    // The new columns of the target's tables, by the source's columns
    private final Map<DBSEntityAttribute, DBSEntityAttribute> addedColumns = new IdentityHashMap<>();
    // The CHECK constraints of columns that are gone before the columns are changed (dropColumnCheck)
    private final Set<DBSObject> droppedColumnChecks = Collections.newSetFromMap(new IdentityHashMap<>());
    // Of the target's session; null until a condition has a backslash (isBackslashMisread)
    private Boolean backslashEscapes;

    private SchemaScriptGenerator(@NotNull DBRProgressMonitor monitor, @NotNull SchemaCompareResult result) throws DBException {
        this.monitor = monitor;
        this.result = result;
        DBSObjectContainer target = result.getTarget();
        this.targetDataSource = target.getDataSource();
        this.executionContext = DBUtils.getDefaultContext(target, false);
        if (targetDataSource == null || executionContext == null) {
            throw new DBException("Target '" + target.getName() + "' is not connected");
        }
        this.keysInCreateTable = SQLCreateTableKeys.isRequired(targetDataSource);
        this.names = result.getNameMapper();
        this.checksScripted = SchemaComparer.isCheckScripted(result.getSource().getDataSource(), targetDataSource);
        this.registry = DBWorkbench.getPlatform().getEditorsRegistry();
        this.tablesChanged = getTablesChanged(result);
        this.dependentIndexes = getDependentIndexes(monitor, result);
    }

    /**
     * The target indexes of the selected table items that the script drops (only in the target, or changed) and that are made
     * on another index of their table ({@code DBSTableIndex.getBaseIndex}).
     */
    @NotNull
    private static Set<DBSObject> getDependentIndexes(@NotNull DBRProgressMonitor monitor, @NotNull SchemaCompareResult result) throws DBException {
        Set<DBSObject> indexes = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SchemaCompareItem item : result.getItems()) {
            if (!item.isSelected() || item.getKind() != SchemaCompareItem.Kind.TABLE) {
                continue;
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.isSelected() && child.getKind() == SchemaCompareItem.Kind.INDEX
                    && child.getTarget() instanceof DBSTableIndex index && index.getBaseIndex(monitor) != null) {
                    indexes.add(index);
                }
            }
        }
        return indexes;
    }

    /**
     * The target tables of the selected items that the script drops, or whose columns (a dropped column, a column whose type
     * or nullability changes) or primary key it drops or changes. A view that reads such a table blocks the change while it
     * is there: PostgreSQL views ("cannot alter type of a column used by a view or rule", a view that groups by the key
     * depends on it), SQL Server views {@code WITH SCHEMABINDING} (5074). Not where the dialect allows the change under a
     * view ({@code SQLDialect.isTableChangeUnderViewAllowed}, Oracle).
     */
    @NotNull
    private static Set<DBSObject> getTablesChanged(@NotNull SchemaCompareResult result) {
        Set<DBSObject> tables = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SchemaCompareItem item : result.getItems()) {
            if (!item.isSelected() || item.getKind() != SchemaCompareItem.Kind.TABLE || item.getTarget() == null) {
                continue;
            }
            if (item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
                tables.add(item.getTarget());
                continue;
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (isScripted(child) && child.getStatus() != SchemaCompareItem.Status.ONLY_IN_SOURCE && changesTable(child)) {
                    tables.add(item.getTarget());
                    break;
                }
            }
        }
        return tables;
    }

    /**
     * Whether the script has a statement for a column's collation ({@link #changeCollation}): not when it is the same, not on SQL Server, and not
     * when the column has already what the target has in its place.
     */
    private boolean isCollationChanged(@NotNull SchemaCompareItem item) throws DBException {
        if (item.getDifferences().stream().noneMatch(d -> d.property() == SchemaCompareItem.Property.COLLATION)) {
            return false;
        }
        DBSEntityAttribute targetColumn = (DBSEntityAttribute) item.getTarget();
        PropertySourceEditable properties = new PropertySourceEditable(newContext(), targetColumn, targetColumn);
        DBSEntityAttribute lookup = getEditableProperty(properties, targetColumn, PROP_COLLATION) == null
            ? null : createColumn(targetColumn.getParentObject());
        if (lookup == null) {
            return false;
        }
        defineCollation(lookup, targetColumn.getParentObject(), (DBSEntityAttribute) item.getSource(), new ArrayList<>());
        return !String.valueOf(SchemaComparer.getCollationName(targetColumn)).equalsIgnoreCase(SchemaComparer.getCollationName(lookup));
    }

    /**
     * Whether the script has a statement for the item, not only a comment that its object was left alone.
     */
    private static boolean isScripted(@NotNull SchemaCompareItem item) {
        return item.isSelected() && !item.isUnread() && !item.isHeldInMemory();
    }

    private static boolean changesTable(@NotNull SchemaCompareItem child) {
        return switch (child.getKind()) {
            case COLUMN -> child.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET || child.getDifferences().stream()
                .anyMatch(d -> d.property() == SchemaCompareItem.Property.TYPE || d.property() == SchemaCompareItem.Property.NULLABLE);
            case PRIMARY_KEY -> child.getStatus() != SchemaCompareItem.Status.DIFFERENT
                || !child.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith);
            default -> false;
        };
    }

    /**
     * The script actions for the selected items: statements and comments (manual steps), in execution order. Empty when
     * nothing is selected.
     */
    @NotNull
    public static List<DBEPersistAction> generate(@NotNull DBRProgressMonitor monitor, @NotNull SchemaCompareResult result) throws DBException {
        SchemaScriptGenerator generator = new SchemaScriptGenerator(monitor, result);
        try {
            generator.keepGeneratedColumns();
            generator.keepHiddenDefaults();
            generator.keepStoredValues();
            generator.planColumnChanges();
            generator.addDependentForeignKeys();
            for (SchemaCompareItem item : result.getItems()) {
                if (monitor.isCanceled()) {
                    break;
                }
                if (item.isSelected()) {
                    generator.addItem(item);
                }
            }
            generator.finishForeignKeyDrops();
            generator.finishNewTables();
            return generator.collect();
        } finally {
            generator.discard();
        }
    }

    @NotNull
    private List<DBEPersistAction> collect() {
        List<DBEPersistAction> actions = new ArrayList<>();
        for (List<DBEPersistAction> phase : List.of(dropForeignKeys, dropCode, dropDependentIndexes, dropIndexes, dropKeys, dropColumns,
            dropTables, dropSequences, sequences, createTables, columns, generatedColumns, addClusteredIndexes, addKeys, autoGeneration, addIndexes,
            addDependentIndexes, addForeignKeys, systemVersioning, createCode, restrictivePolicies, permissivePolicies, dropRowSecurity,
            descriptions)) {
            for (DBEPersistAction action : phase) {
                actions.add(phase == createCode ? action : withLineFeeds(action));
            }
        }
        if (descriptionsLost) {
            actions.add(comment(SchemaCompareMessages.script_descriptions_not_copied));
        }
        return actions;
    }

    /**
     * A statement that the driver writes has the platform's line breaks, and the rest of the script has LF. Those in a default,
     * a CHECK or a description belong to the value.
     */
    @NotNull
    private DBEPersistAction withLineFeeds(@NotNull DBEPersistAction action) {
        String script = action.getScript();
        DBPDataSource dataSource = result.getTarget().getDataSource();
        if (script == null || dataSource == null || !script.contains("\r\n")) { //$NON-NLS-1$
            return action;
        }
        return new SQLDatabasePersistAction(
            action.getTitle(), DefinitionText.withLineFeeds(dataSource, script), action.getType(), action.isComplex());
    }

    private void discard() {
        for (int i = contexts.size() - 1; i >= 0; i--) {
            try {
                contexts.get(i).resetChanges(true);
            } catch (RuntimeException e) {
                log.warn("Can't undo the model changes of the schema compare script", e); //$NON-NLS-1$
            }
        }
        contexts.clear();
    }

    //////////////////////////////////////////////////////////
    // Items

    private void addItem(@NotNull SchemaCompareItem item) throws DBException {
        if (item.getUnreadReason() != null) {
            List<DBEPersistAction> phase = switch (item.getKind()) {
                case SEQUENCE -> sequences;
                case TABLE -> columns;
                default -> createCode;
            };
            phase.add(noteRefused(item.getTarget() != null ? item.getTarget() : requireSource(item), item.getUnreadReason()));
            return;
        }
        if (item.getUnreadDescriptionReason() != null && item.isOwnSelected()) {
            descriptions.add(comment(NLS.bind(SchemaCompareMessages.script_description_unread,
                getNoteName(requireTarget(item)), item.getUnreadDescriptionReason())));
        }
        boolean partUnread = item.isUnread() && item.getParent() != null
            && item.getParent().getDifferences().stream().anyMatch(SchemaScriptGenerator::isPartUnread);
        if (partUnread || item.isHeldInMemory()) {
            DBSObject object = item.getTarget() != null ? item.getTarget() : requireSource(item);
            columns.add(comment(NLS.bind(partUnread ? SchemaCompareMessages.script_object_held : SchemaCompareMessages.script_object_held_in_memory,
                item.getKind() == SchemaCompareItem.Kind.COLUMN
                ? getNoteName(object.getParentObject()) + "." + object.getName() : getNoteName(object)))); //$NON-NLS-1$
            return;
        }
        if (item.isUnread()) {
            if (item.getTarget() != null && heldForeignKeys.contains(item.getTarget())) {
                return;
            }
            if (item.getKind() == SchemaCompareItem.Kind.ROUTINE) {
                createCode.add(comment(NLS.bind(SchemaCompareMessages.script_routine_unread, item.getName())));
                return;
            }
            addForeignKeys.add(comment(NLS.bind(SchemaCompareMessages.script_foreign_key_unread,
                getNoteName(item.getTarget() != null ? item.getTarget() : requireSource(item)))));
            return;
        }
        switch (item.getStatus()) {
            case ONLY_IN_TARGET -> {
                drop(item.getKind(), requireTarget(item));
                if (item.getKind() == SchemaCompareItem.Kind.PRIMARY_KEY) {
                    restoreNotNull(getSourceTable(item));
                }
            }
            case ONLY_IN_SOURCE -> create(item);
            case DIFFERENT -> change(item);
        }
    }

    @NotNull
    private DBEPersistAction noteRefused(@NotNull DBSObject object, @NotNull String reason) throws DBException {
        return comment(NLS.bind(SchemaCompareMessages.script_object_unread, getNoteName(object), reason));
    }

    /**
     * Whether columns, keys or indexes of a table are unread, not its description.
     */
    private static boolean isPartUnread(@NotNull SchemaCompareItem.Difference difference) {
        return difference.property() == SchemaCompareItem.Property.UNREAD && (difference.sourceValue() != null || difference.targetValue() != null);
    }

    /**
     * Whether the object stays as it is but for its description, which may be unread.
     */
    private static boolean isDescription(@NotNull SchemaCompareItem.Difference difference) {
        return difference.property() == SchemaCompareItem.Property.DESCRIPTION
            || difference.property() == SchemaCompareItem.Property.UNREAD && !isPartUnread(difference);
    }

    /**
     * Whether a key or index with this difference stays: its description, or its options ({@link #changeIndexOptions}).
     */
    static boolean isKeptWith(@NotNull SchemaCompareItem.Difference difference) {
        return isDescription(difference) || difference.property() == SchemaCompareItem.Property.OPTIONS;
    }

    @NotNull
    private static DBSObject requireTarget(@NotNull SchemaCompareItem item) {
        DBSObject target = item.getTarget();
        if (target == null) {
            throw new IllegalStateException("No target object for " + item);
        }
        return target;
    }

    @NotNull
    private static DBSObject requireSource(@NotNull SchemaCompareItem item) {
        DBSObject source = item.getSource();
        if (source == null) {
            throw new IllegalStateException("No source object for " + item);
        }
        return source;
    }

    /**
     * Whether an item is a key or foreign key of an existing table that the target can't add or change
     * ({@link #keysInCreateTable}).
     */
    private boolean isKeyOfFixedTable(@NotNull SchemaCompareItem item) {
        return keysInCreateTable && switch (item.getKind()) {
            case PRIMARY_KEY, UNIQUE_KEY, FOREIGN_KEY -> true;
            default -> false;
        };
    }

    private void create(@NotNull SchemaCompareItem item) throws DBException {
        DBSObject source = requireSource(item);
        if (isKeyOfFixedTable(item)) {
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getNoteName(source))));
            return;
        }
        switch (item.getKind()) {
            case TABLE -> createTable((DBSEntity) source);
            case VIEW -> {
                createFromDefinition(source, createCode);
                if (result.isSameDialect()) {
                    noteSecurityPolicies(source, createCode);
                }
            }
            case ROUTINE -> createFromDefinition(source, createCode);
            case SEQUENCE -> createFromDefinition(source, sequences);
            case TRIGGER -> createFromDefinition(source, createCode);
            case COLUMN -> addColumn(getTargetTable(item), (DBSEntityAttribute) source);
            case PRIMARY_KEY -> addNew(source, getKeyPhase((DBSEntityConstraint) source),
                addKey(getTargetTableName(item), getSourceTable(item), (DBSEntityConstraint) source, null, CLAUSE_PRIMARY_KEY));
            case UNIQUE_KEY -> addNew(source, getKeyPhase((DBSEntityConstraint) source),
                addKey(getTargetTableName(item), getSourceTable(item), (DBSEntityConstraint) source, null, CLAUSE_UNIQUE));
            case FOREIGN_KEY -> addNew(source, addForeignKeys,
                addForeignKey(getTargetTableName(item), getSourceTable(item), (DBSEntityAssociation) source));
            case CHECK -> addCheck(getTargetTableName(item), getTargetTable(item), getSourceTable(item),
                SchemaComparer.readCheck(monitor, (DBSEntityConstraint) source));
            case INDEX -> noteDescription(source, addTableIndex(getTargetTableName(item), getSourceTable(item), (DBSTableIndex) source, null));
        }
    }

    private void change(@NotNull SchemaCompareItem item) throws DBException {
        if (item.getKind() == SchemaCompareItem.Kind.TABLE) {
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.getKind() == SchemaCompareItem.Kind.CHECK && child.getTarget() instanceof DBSEntityConstraint check && isScripted(child)) {
                    dropColumnCheck(child, check);
                }
            }
            int firstColumnChange = columns.size();
            // SQL Server takes a column set only while the table has no sparse column
            SchemaCompareItem columnSet = null;
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.isSelected() && child.getKind() == SchemaCompareItem.Kind.COLUMN
                    && child.getStatus() == SchemaCompareItem.Status.ONLY_IN_SOURCE && isColumnSet(requireSource(child))) {
                    columnSet = child;
                    addItem(child);
                }
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.isSelected() && child != columnSet && !isRowSecurity(child)) {
                    addItem(child);
                }
            }
            changeRowSecurity(item);
            changeSecurityPolicies(item);
            remakeIndexes(requireTarget(item), columns.subList(firstColumnChange, columns.size()));
            if (item.isOwnSelected()) {
                noteTableDifferences(item);
            }
            changeDescription(item, null);
            return;
        }
        changeSecurityPolicies(item);
        // A view with such children has the same definition and only its indexes differ (SchemaComparer.compareView)
        if (item.getKind() == SchemaCompareItem.Kind.VIEW && !item.getChildren().stream().allMatch(SchemaScriptGenerator::isRowSecurity)) {
            changeViewIndexes(item);
            changeDescription(item, null);
            return;
        }
        if (!item.getChildren().isEmpty() && !item.isOwnSelected()) {
            // Only its security policies are selected: the view itself stays
            return;
        }
        DBSObject source = requireSource(item);
        DBSObject target = requireTarget(item);
        // Only the description or the options differ: they are set in place, the object stays
        boolean kept = item.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith);
        if (kept && item.getKind() != SchemaCompareItem.Kind.COLUMN) {
            changeIndexOptions(item);
            changeDescription(item, null);
            return;
        }
        if (isKeyOfFixedTable(item)) {
            // The target's key stays: without it the table would be left with neither
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_key, getNoteName(target))));
            return;
        }
        switch (item.getKind()) {
            case VIEW, ROUTINE, TRIGGER -> changeDescription(item, replaceDefinition(item.getKind(), source, target));
            case SEQUENCE -> alterSequence((DBSSequence) source, (DBSSequence) target, item);
            case COLUMN -> modifyColumn((DBSEntityAttribute) source, (DBSEntityAttribute) target, item);
            case PRIMARY_KEY -> {
                if (keepTargetKey(item, noteKeyNotIndexable(getSourceTable(item), (DBSEntityConstraint) source, CLAUSE_PRIMARY_KEY, true), addKeys)) {
                    return;
                }
                drop(item.getKind(), target);
                restoreNotNull(getSourceTable(item));
                changeDescription(item, recreated(getKeyPhase((DBSEntityConstraint) source),
                    addKey(getTargetTableName(item), getSourceTable(item), (DBSEntityConstraint) source,
                        findKeyIndex(getTargetTable(item), (DBSEntityConstraint) target), CLAUSE_PRIMARY_KEY)));
            }
            case UNIQUE_KEY -> {
                if (keepTargetKey(item, noteKeyNotIndexable(getSourceTable(item), (DBSEntityConstraint) source, CLAUSE_UNIQUE, true), addKeys)) {
                    return;
                }
                drop(item.getKind(), target);
                changeDescription(item, recreated(getKeyPhase((DBSEntityConstraint) source),
                    addKey(getTargetTableName(item), getSourceTable(item), (DBSEntityConstraint) source,
                        findKeyIndex(getTargetTable(item), (DBSEntityConstraint) target), CLAUSE_UNIQUE)));
            }
            case FOREIGN_KEY -> {
                if (keepTargetKey(item, noteForeignKeyNotIndexable(getSourceTable(item), (DBSEntityAssociation) source, true), addForeignKeys)) {
                    return;
                }
                drop(item.getKind(), target);
                changeDescription(item, recreated(addForeignKeys,
                    addForeignKey(getTargetTableName(item), getSourceTable(item), (DBSEntityAssociation) source)));
            }
            case CHECK -> changeCheck(item, (DBSEntityConstraint) source, (DBSEntityConstraint) target);
            case INDEX -> {
                if (keepTargetKey(item, noteIndexNotIndexable(getSourceTable(item), (DBSTableIndex) source, true), addIndexes)) {
                    return;
                }
                DBEPersistAction action = addTableIndex(getTargetTableName(item), getSourceTable(item), (DBSTableIndex) source,
                    (DBSTableIndex) target);
                if (action.getType() == DBEPersistAction.ActionType.COMMENT) {
                    // The target's index stays: without it the table would be left with neither
                    changeDescription(item, null);
                    return;
                }
                noteUniqueIndexKeys((DBSTableIndex) source, (DBSTableIndex) target);
                drop(item.getKind(), target);
                changeDescription(item, new Replacement(action.getScript(), true));
            }
            default -> throw new IllegalStateException("Unexpected item " + item);
        }
    }

    /**
     * Makes the columns NOT NULL again that an Oracle table loses it for with its primary key, if the source has them NOT NULL
     * outside of its key. The columns themselves show no difference: both are NOT NULL as long as the key is there, and Oracle
     * refuses the statement until then (ORA-01442), so it belongs to the change of the key.
     */
    private void restoreNotNull(@NotNull DBSEntity sourceTable) throws DBException {
        if (!DIALECT_ORACLE.equals(targetDataSource.getSQLDialect().getDialectId())) {
            return;
        }
        for (DBSEntityAttribute sourceColumn : SchemaComparer.getColumns(monitor, sourceTable, result.isSameDialect())) {
            DBSEntityAttribute targetColumn = getTargetColumn(sourceTable, sourceColumn.getName());
            if (targetColumn != null && sourceColumn.isRequired() && !SchemaComparer.isPrimaryKeyColumn(monitor, sourceColumn)
                && SchemaComparer.isRequiredByKey(monitor, targetColumn)) {
                dropDisabledNotNull(targetColumn);
                columns.add(new SQLDatabasePersistAction("Restore NOT NULL", //$NON-NLS-1$
                    "ALTER TABLE " + getFullName(targetColumn.getParentObject()) + " MODIFY " + DBUtils.getQuotedIdentifier(targetColumn) //$NON-NLS-1$ //$NON-NLS-2$
                        + " " + CLAUSE_NOT_NULL)); //$NON-NLS-1$
            }
        }
    }

    /**
     * Drops a disabled NOT NULL of an Oracle column that gets an enforced one: Oracle takes no second one (ORA-01442).
     */
    private void dropDisabledNotNull(@NotNull DBSEntityAttribute targetColumn) throws DBException {
        if (DIALECT_ORACLE.equals(targetDataSource.getSQLDialect().getDialectId())) {
            DBSEntityConstraint disabled = SchemaComparer.getNotNullCheck(monitor, targetColumn, true);
            if (disabled != null) {
                drop(SchemaCompareItem.Kind.CHECK, disabled);
            }
        }
    }

    /**
     * Leaves the target's key or index as it is when the target can't have the source's: without it the table would be left
     * with neither.
     *
     * @param note says so, null when the target can have the source's
     */
    private boolean keepTargetKey(
        @NotNull SchemaCompareItem item,
        @Nullable DBEPersistAction note,
        @NotNull List<DBEPersistAction> phase
    ) throws DBException {
        if (note == null) {
            return false;
        }
        phase.add(note);
        changeDescription(item, null);
        return true;
    }

    /**
     * Writes a comment for each difference of the table itself that the script leaves to the user.
     */
    private void noteTableDifferences(@NotNull SchemaCompareItem item) throws DBException {
        String table = getNoteName(requireTarget(item));
        for (SchemaCompareItem.Difference difference : item.getDifferences()) {
            if (isPartUnread(difference)) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_table_unread, new Object[]{table,
                    CommonUtils.isEmpty(difference.sourceValue()) ? "-" : difference.sourceValue(), //$NON-NLS-1$
                    CommonUtils.isEmpty(difference.targetValue()) ? "-" : difference.targetValue()}))); //$NON-NLS-1$
            } else if (difference.property() == SchemaCompareItem.Property.CHECK) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_table, table, CLAUSE_CHECK)));
            } else if (difference.property() == SchemaCompareItem.Property.DEFINITION) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_table_definition_differs, table)));
            } else if (SchemaComparer.isHeapOptions(difference)) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_heap_options, new Object[]{table,
                    CommonUtils.isEmpty(difference.sourceValue()) ? "-" : difference.sourceValue(), //$NON-NLS-1$
                    CommonUtils.isEmpty(difference.targetValue()) ? "-" : difference.targetValue()}))); //$NON-NLS-1$
            } else if (difference.property() == SchemaCompareItem.Property.OPTIONS && isBetweenSQLServers()
                && !SchemaComparer.isMemoryOptions(difference)) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_table, table, SchemaComparer.CLAUSE_SYSTEM_VERSIONING)));
            } else if (difference.property() == SchemaCompareItem.Property.OPTIONS) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_options, new Object[]{table,
                    CommonUtils.isEmpty(difference.sourceValue()) ? "-" : difference.sourceValue(), //$NON-NLS-1$
                    CommonUtils.isEmpty(difference.targetValue()) ? "-" : difference.targetValue()}))); //$NON-NLS-1$
            }
        }
    }

    /**
     * Sets the options of a SQL Server index that {@code ALTER INDEX … SET} changes in place, and writes a comment for the
     * others and for those of a key: they need the index built again, which is the user's call on a large table.
     */
    private void changeIndexOptions(@NotNull SchemaCompareItem item) throws DBException {
        if (item.getDifferences().stream().noneMatch(d -> d.property() == SchemaCompareItem.Property.OPTIONS)) {
            return;
        }
        boolean index = item.getKind() == SchemaCompareItem.Kind.INDEX;
        DBSObject source = index ? requireSource(item) : SchemaComparer.getKeyIndex((DBSEntityConstraint) requireSource(item));
        DBSObject target = index ? requireTarget(item) : SchemaComparer.getKeyIndex((DBSEntityConstraint) requireTarget(item));
        if (source == null || target == null) {
            return;
        }
        List<String> changed = new ArrayList<>();
        Set<String> settable = new HashSet<>();
        if (index) {
            List<String> sourceValues = readOptions(source, SchemaComparer.PROP_INDEX_SETTABLE_OPTIONS);
            for (String targetValue : readOptions(target, SchemaComparer.PROP_INDEX_SETTABLE_OPTIONS)) {
                String name = getOptionName(targetValue);
                for (String sourceValue : sourceValues) {
                    if (getOptionName(sourceValue).equals(name)) {
                        settable.add(name);
                        if (!sourceValue.equals(targetValue)) {
                            changed.add(sourceValue);
                        }
                    }
                }
            }
        }
        if (!changed.isEmpty()) {
            addIndexes.add(new SQLDatabasePersistAction("Set index options", "ALTER INDEX " + DBUtils.getQuotedIdentifier(target) //$NON-NLS-1$ //$NON-NLS-2$
                + " ON " + getTargetTableName(item) + " SET (" + String.join(", ", changed) + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        List<String> sourceOptions = readOptions(source, SchemaComparer.PROP_INDEX_OPTIONS);
        List<String> targetOptions = readOptions(target, SchemaComparer.PROP_INDEX_OPTIONS);
        sourceOptions.removeIf(option -> settable.contains(getOptionName(option)));
        targetOptions.removeIf(option -> settable.contains(getOptionName(option)));
        if (!sourceOptions.equals(targetOptions)) {
            addIndexes.add(comment(NLS.bind(SchemaCompareMessages.script_index_options, new Object[]{getNoteName(requireTarget(item)),
                sourceOptions.isEmpty() ? "-" : SchemaComparer.toOptionsText(sourceOptions), //$NON-NLS-1$
                targetOptions.isEmpty() ? "-" : SchemaComparer.toOptionsText(targetOptions)}))); //$NON-NLS-1$
        }
    }

    @NotNull
    private List<String> readOptions(@NotNull DBSObject index, @NotNull String property) throws DBException {
        List<String> options = new ArrayList<>();
        if (SchemaComparer.readHiddenProperty(monitor, index, property) instanceof List<?> values) {
            values.forEach(value -> options.add(String.valueOf(value)));
        }
        return options;
    }

    @NotNull
    private static String getOptionName(@NotNull String option) {
        int end = option.indexOf(' ');
        return end < 0 ? option : option.substring(0, end);
    }

    /**
     * The options that make a driver write an object for the target's server ({@link DBPScriptObject#OPTION_DDL_TARGET}).
     */
    @NotNull
    private DBPScriptObject.DDLTarget addTarget(@NotNull Map<String, Object> options) {
        DBPScriptObject.DDLTarget target = new DBPScriptObject.DDLTarget(targetDataSource, new ArrayList<>());
        options.put(DBPScriptObject.OPTION_DDL_TARGET, target);
        return target;
    }

    private void noteOptionsLeftOut(
        @NotNull DBSObject source,
        @NotNull DBPScriptObject.DDLTarget target,
        @NotNull List<DBEPersistAction> phase
    ) throws DBException {
        if (!target.leftOut().isEmpty() && optionsLeftOut.add(source)) {
            phase.add(comment(NLS.bind(SchemaCompareMessages.script_options_left_out, getNoteName(source), String.join(", ", target.leftOut())))); //$NON-NLS-1$
        }
    }

    /**
     * Adds the statement that makes a dropped key again to its phase.
     */
    @NotNull
    private static Replacement recreated(@NotNull List<DBEPersistAction> phase, @NotNull DBEPersistAction action) {
        phase.add(action);
        return new Replacement(action.getScript(), true);
    }

    /**
     * Sets or clears the target object's description like the source's, when the item's own differences have it and are
     * selected ({@link SchemaCompareItem#isOwnSelected}). Through the target driver's object manager, as the Properties
     * screen does: it writes the database's own statement (SQL Server {@code sp_add/update/dropextendedproperty},
     * PostgreSQL and Oracle {@code COMMENT ON}, MySQL {@code ALTER TABLE … COMMENT}, {@code MODIFY COLUMN … COMMENT}).
     * Not when the statement that replaces the object writes the description already (Oracle view DDL, MySQL routine
     * COMMENT); a note when the driver can't change it. One that is dropped and made again: {@link #describeRemade}.
     */
    private void changeDescription(@NotNull SchemaCompareItem item, @Nullable Replacement replacement) throws DBException {
        if (replacement != null && replacement.dropped()) {
            // Also one that both sides have: it goes with the target's object
            DBSObject source = requireSource(item);
            DBSObject target = requireTarget(item);
            describeRemade(source, target, replacement.text());
            if (item.getKind() == SchemaCompareItem.Kind.PRIMARY_KEY || item.getKind() == SchemaCompareItem.Kind.UNIQUE_KEY) {
                // PostgreSQL and SQL Server describe the key and its index apart, MySQL only the index
                DBSTableIndex sourceIndex = findKeyIndex(getSourceTable(item), (DBSEntityConstraint) source);
                DBSTableIndex targetIndex = findKeyIndex(getTargetTable(item), (DBSEntityConstraint) target);
                if (sourceIndex != null && targetIndex != null) {
                    describeRemade(sourceIndex, targetIndex, replacement.text());
                }
            }
            return;
        }
        SchemaCompareItem.Difference difference = getDescriptionDifference(item);
        if (difference == null || !item.isOwnSelected()) {
            return;
        }
        DBSObject target = requireTarget(item);
        String description = difference.sourceValue();
        if (replacement != null && description != null && replacement.text().contains(SQLUtils.quoteString(target, description))) {
            return;
        }
        DBECommandContext context = newContext();
        if (!setDescription(new PropertySourceEditable(context, target, target), target, description)) {
            descriptions.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_description, getFullName(target))));
            return;
        }
        render(context, new HashMap<>(), descriptions);
    }

    /**
     * Describes an object that the script drops and makes again: a description goes with the dropped one. It is the source's, and
     * the target's own where descriptions aren't compared (another product). A note when the driver has no statement for it, or
     * when the server names the new object.
     *
     * @param target the dropped object
     * @param statement the one that makes it again
     */
    private void describeRemade(@NotNull DBSObject source, @NotNull DBSObject target, @NotNull String statement) throws DBException {
        if (isTriggerHeader(target)) {
            return;
        }
        String description = readNewDescription(source);
        DBSObject described = source;
        if (!result.isSameDialect()) {
            descriptionsLost |= source != target && description != null;
            description = readNewDescription(target);
            described = target;
        }
        if (description == null || statement.contains(SQLUtils.quoteString(target, description))) {
            return;
        }
        DBSObject named = isNamedAs(statement, described) ? described : isNamedAs(statement, target) ? target : null;
        if (named != null && target instanceof DBSDescriptionStatement describable) {
            descriptions.add(new SQLDatabasePersistAction("Describe " + named.getName(), //$NON-NLS-1$
                describable.getDescriptionStatement(named.getName(), description)));
        } else {
            descriptions.add(comment(NLS.bind(described == target ? SchemaCompareMessages.script_own_description_lost
                : SchemaCompareMessages.script_description_not_set, getFullName(target))));
        }
    }

    /**
     * Whether the statement makes a constraint or an index with the object's name, and doesn't leave the name to the server.
     */
    private static boolean isNamedAs(@NotNull String statement, @NotNull DBSObject object) {
        String quoted = DBUtils.getQuotedIdentifier(object);
        for (String word : List.of("CONSTRAINT ", "INDEX ")) { //$NON-NLS-1$ //$NON-NLS-2$
            int start = statement.indexOf(word);
            if (start >= 0) {
                String rest = statement.substring(start + word.length());
                if (rest.startsWith(quoted + " ") || rest.startsWith(object.getName() + " ")) { //$NON-NLS-1$ //$NON-NLS-2$
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The index that the database keeps for a key under the key's name.
     */
    @Nullable
    private DBSTableIndex findKeyIndex(@NotNull DBSEntity entity, @NotNull DBSEntityConstraint key) throws DBException {
        return entity instanceof DBSTable table ? DBUtils.findObject(table.getIndexes(monitor), key.getName()) : null;
    }

    /**
     * The model's description of an Oracle trigger is the header of its definition.
     */
    private static boolean isTriggerHeader(@NotNull DBSObject object) {
        return object instanceof DBSTrigger && DIALECT_ORACLE.equals(object.getDataSource().getSQLDialect().getDialectId());
    }

    @Nullable
    private static SchemaCompareItem.Difference getDescriptionDifference(@NotNull SchemaCompareItem item) {
        for (SchemaCompareItem.Difference difference : item.getDifferences()) {
            if (difference.property() == SchemaCompareItem.Property.DESCRIPTION) {
                return difference;
            }
        }
        return null;
    }

    /**
     * Sets an object's description through the first editable description property of its driver
     * ({@link SchemaComparer#DESCRIPTION_PROPERTIES}); none is an empty one, which the managers clear. False when the
     * driver has none to change.
     */
    private boolean setDescription(@NotNull PropertySourceEditable properties, @NotNull Object object, @Nullable String description) {
        for (String id : SchemaComparer.DESCRIPTION_PROPERTIES) {
            if (setProperty(properties, object, id, CommonUtils.notEmpty(description))) {
                return true;
            }
        }
        return false;
    }

    /**
     * MySQL has the description of a column in its declaration. A statement for it alone would repeat the declaration.
     */
    private boolean isDescribedInDeclaration(@NotNull DBSObject object) {
        return result.isSameDialect() && object instanceof DBSEntityAttribute
            && DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId());
    }

    private void describeNewTable(
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity table,
        @NotNull Map<String, DBSEntityAttribute> newColumns
    ) throws DBException {
        describeNew(table, table, sourceTable);
        for (DBSEntityAttribute sourceColumn : SchemaComparer.getColumns(monitor, sourceTable, result.isSameDialect())) {
            DBSEntityAttribute column = newColumns.get(sourceColumn.getName());
            if (column != null) {
                describeNew(table, column, sourceColumn);
            }
        }
    }

    /**
     * Describes a new table or a new column like the source's, with the statement for one that exists: in a CREATE TABLE only
     * some of the managers write the descriptions of the columns.
     */
    private void describeNew(@NotNull DBSEntity table, @NotNull DBSObject object, @NotNull DBSObject source) throws DBException {
        String description = isDescribedInDeclaration(object) ? null : readNewDescription(source);
        if (description == null) {
            return;
        }
        if (!result.isSameDialect()) {
            descriptionsLost = true;
            return;
        }
        Map<DBPSaveableObject, String> marked = new IdentityHashMap<>();
        try {
            markPersisted(table, marked);
            markPersisted(object, marked);
            DBECommandContext context = newContext();
            if (setDescription(new PropertySourceEditable(context, object, object), object, description)) {
                render(context, new HashMap<>(), descriptions);
            } else {
                descriptionsLost = true;
            }
        } finally {
            unmarkPersisted(marked);
        }
    }

    /**
     * The description for a new object. One that the server refuses to read gets a note: the object is made without it.
     */
    @Nullable
    private String readNewDescription(@NotNull DBSObject source) throws DBException {
        try {
            return SchemaComparer.readDescription(monitor, source);
        } catch (DBException e) {
            SchemaComparer.checkRefused(monitor, e, source);
            descriptions.add(comment(NLS.bind(SchemaCompareMessages.script_description_unread, getNoteName(source), SchemaComparer.getReason(e))));
            return null;
        }
    }

    private void addNew(@NotNull DBSObject source, @NotNull List<DBEPersistAction> phase, @NotNull DBEPersistAction action) throws DBException {
        phase.add(action);
        noteDescription(source, action);
    }

    /**
     * Says that a new object is made without the source's description: the script has only the text that makes it, and no
     * object of the target to describe. Not when the text has the description (MySQL routines).
     */
    private void noteDescription(@NotNull DBSObject source, @NotNull DBEPersistAction action) throws DBException {
        if (action.getType() == DBEPersistAction.ActionType.COMMENT || isTriggerHeader(source)) {
            return;
        }
        String description = readNewDescription(source);
        if (description == null || action.getScript().contains(SQLUtils.quoteString(source, description))) {
            return;
        }
        if (result.isSameDialect()) {
            descriptions.add(comment(NLS.bind(SchemaCompareMessages.script_description_not_set, getNoteName(source))));
        } else {
            descriptionsLost = true;
        }
    }

    @NotNull
    private static DBSEntity getSourceTable(@NotNull SchemaCompareItem item) {
        SchemaCompareItem parent = item.getParent();
        if (parent == null || !(parent.getSource() instanceof DBSEntity table)) {
            throw new IllegalStateException("No source table for " + item);
        }
        return table;
    }

    @NotNull
    private static DBSEntity getTargetTable(@NotNull SchemaCompareItem item) {
        SchemaCompareItem parent = item.getParent();
        if (parent == null || !(parent.getTarget() instanceof DBSEntity table)) {
            throw new IllegalStateException("No target table for " + item);
        }
        return table;
    }

    @NotNull
    private static String getTargetTableName(@NotNull SchemaCompareItem item) {
        return DBUtils.getObjectFullName(getTargetTable(item), DBPEvaluationContext.DDL);
    }

    //////////////////////////////////////////////////////////
    // Object managers

    /**
     * A command context that is only read for its statements. Property changes are applied and undone with it (the managers
     * write the new values), but the objects its commands drop and make are not taken out of or put into the shared model:
     * an explorer refresh during the script would read them again, and the undo would then add the old ones once more.
     */
    @NotNull
    private DBECommandContext newContext() {
        DBECommandContext context = new AbstractCommandContext(executionContext, false) {
            @Override
            public void addCommand(
                @NotNull DBECommand<?> command,
                @Nullable DBECommandReflector reflector,
                boolean execute,
                @Nullable DBECommand<?> linkedCommand
            ) {
                boolean objectList = reflector instanceof AbstractObjectManager.AbstractObjectReflector;
                super.addCommand(command, objectList ? null : reflector, execute, linkedCommand);
            }
        };
        contexts.add(context);
        return context;
    }

    @NotNull
    private static Map<String, Object> createOptions() {
        Map<String, Object> options = new HashMap<>();
        // The configuration dialogs of new objects are UI; the values are set here
        options.put(SQLObjectEditor.OPTION_SKIP_CONFIGURATION, true);
        return options;
    }

    private void render(@NotNull DBECommandContext context, @NotNull Map<String, Object> options, @NotNull List<DBEPersistAction> phase) throws DBException {
        // The whole script runs in the target database/schema and is to stay there (it starts with the switch to the target,
        // and its query window runs there): a manager's switch back to the execution context's default in the middle of
        // the script would move the statements after it elsewhere
        Map<String, Object> actionOptions = new HashMap<>(options);
        actionOptions.put(DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE, true);
        actionOptions.put(DBPScriptObject.OPTION_STATEMENTS_COMMIT, true);
        for (DBECommand<?> command : context.getFinalCommands()) {
            command.validateCommand(monitor, actionOptions);
            DBEPersistAction[] actions = command.getPersistActions(monitor, executionContext, actionOptions);
            if (actions != null) {
                phase.addAll(List.of(actions));
            }
        }
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private <T> T getManager(@NotNull Class<?> objectClass, @NotNull Class<T> managerType) {
        return registry.getObjectManager(objectClass, managerType);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void drop(@NotNull SchemaCompareItem.Kind kind, @NotNull DBSObject object) throws DBException {
        if (kind == SchemaCompareItem.Kind.CHECK) {
            if (droppedColumnChecks.contains(object)) {
                return;
            }
            dropKeys.add(new SQLDatabasePersistAction("Drop CHECK", //$NON-NLS-1$
                "ALTER TABLE " + getFullName(object.getParentObject()) + getDropCheckClause(object))); //$NON-NLS-1$
            return;
        }
        List<DBEPersistAction> phase = switch (kind) {
            case TABLE -> dropTables;
            case VIEW, ROUTINE, TRIGGER -> dropCode;
            case SEQUENCE -> dropSequences;
            case COLUMN -> dropColumns;
            case PRIMARY_KEY, UNIQUE_KEY, CHECK -> dropKeys;
            case FOREIGN_KEY -> dropForeignKeys;
            case INDEX -> dependentIndexes.contains(object) ? dropDependentIndexes : dropIndexes;
            case ROW_SECURITY, POLICY -> throw new IllegalStateException("Written with its table: " + object.getName());
        };
        DBEObjectMaker maker = getManager(object.getClass(), DBEObjectMaker.class);
        if (maker == null || !maker.canDeleteObject(object) || keysInCreateTable && isHeldByKey(kind, object)) {
            phase.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_drop, getNoteName(object))));
            return;
        }
        DBEPersistAction periodNote = kind == SchemaCompareItem.Kind.COLUMN ? notePeriodColumn(object.getParentObject().getName(), object) : null;
        if (periodNote != null) {
            phase.add(periodNote);
            return;
        }
        if (keysInCreateTable && kind == SchemaCompareItem.Kind.FOREIGN_KEY) {
            droppedForeignKeys.computeIfAbsent(object.getParentObject(), table -> new ArrayList<>()).add(object);
            return;
        }
        delete(maker, object, phase);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void delete(@NotNull DBEObjectMaker maker, @NotNull DBSObject object, @NotNull List<DBEPersistAction> phase) throws DBException {
        DBECommandContext context = newContext();
        Map<String, Object> options = new HashMap<>();
        maker.deleteObject(context, object, options);
        render(context, options, phase);
    }

    /**
     * Whether an object of a target that takes keys in CREATE TABLE only is a primary or unique key, or a column of one:
     * the key can't be dropped, and SQLite refuses to drop its column ("cannot drop UNIQUE column").
     */
    private boolean isHeldByKey(@NotNull SchemaCompareItem.Kind kind, @NotNull DBSObject object) throws DBException {
        return switch (kind) {
            case PRIMARY_KEY, UNIQUE_KEY -> true;
            case COLUMN -> isKeyColumn((DBSEntityAttribute) object);
            default -> false;
        };
    }

    private boolean isKeyColumn(@NotNull DBSEntityAttribute column) throws DBException {
        DBSEntity table = column.getParentObject();
        List<DBSEntityConstraint> keys = new ArrayList<>(SchemaComparer.getUniqueKeys(monitor, table));
        DBSEntityConstraint primaryKey = SchemaComparer.getPrimaryKey(monitor, table);
        if (primaryKey != null) {
            keys.add(primaryKey);
        }
        String name = column.getName().toLowerCase(Locale.ROOT);
        for (DBSEntityConstraint key : keys) {
            if (toLowerCase(SchemaComparer.getColumnNames(monitor, key)).contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drops the foreign keys of each table together ({@link #droppedForeignKeys}). A comment with the driver's reason where
     * it can't (SQLite: the table can't be rebuilt while foreign keys are enforced and a table references it).
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void finishForeignKeyDrops() throws DBException {
        for (List<DBSObject> foreignKeys : droppedForeignKeys.values()) {
            DBECommandContext context = newContext();
            Map<String, Object> options = new HashMap<>();
            try {
                for (DBSObject foreignKey : foreignKeys) {
                    DBEObjectMaker maker = getManager(foreignKey.getClass(), DBEObjectMaker.class);
                    maker.deleteObject(context, foreignKey, options);
                }
                render(context, options, dropForeignKeys);
            } catch (DBDatabaseException e) {
                throw e;
            } catch (DBException e) {
                for (DBSObject foreignKey : foreignKeys) {
                    dropForeignKeys.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_drop, getNoteName(foreignKey))));
                }
                dropForeignKeys.add(comment(e.getMessage()));
            }
        }
    }

    @NotNull
    private static String getFullName(@NotNull DBSObject object) {
        return DBUtils.getObjectFullName(object, DBPEvaluationContext.UI);
    }

    /**
     * An object's name for a comment, an index's always with its table. In the script of a target that takes keys in CREATE TABLE only, a table's column or
     * key is named with its table, which the full name of its driver may leave out, and a key known by the index the
     * database made for it by its columns: many comments there say what is left to do by hand.
     */
    @NotNull
    private String getNoteName(@NotNull DBSObject object) throws DBException {
        if (!(object.getParentObject() instanceof DBSEntity table)) {
            return getFullName(object);
        }
        if (!keysInCreateTable) {
            // Some drivers leave the table out, and two tables of a schema can each have an index of that name
            return object instanceof DBSTableIndex ? getNoteName(table) + "." + object.getName() : getFullName(object); //$NON-NLS-1$
        }
        if (object instanceof DBSTableIndex index && SchemaComparer.isKeyIndex(index)) {
            return table.getName() + " " + CLAUSE_UNIQUE + " (" + String.join(", ", SchemaComparer.getColumnNames(monitor, index)) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        return table.getName() + "." + object.getName(); //$NON-NLS-1$
    }

    /**
     * The column manager of a table class (the attribute type among the table manager's child types), or null.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    private SQLObjectEditor<DBSEntityAttribute, DBSEntity> getColumnManager(@NotNull Class<?> tableClass) {
        DBEStructEditor<?> tableManager = getManager(tableClass, DBEStructEditor.class);
        if (tableManager == null) {
            return null;
        }
        Class<? extends DBSEntityAttribute> columnClass = BeanUtils.findAssignableType(tableManager.getChildTypes(), DBSEntityAttribute.class);
        return columnClass == null ? null : getManager(columnClass, SQLObjectEditor.class);
    }

    @SuppressWarnings("unchecked")
    private void createTable(@NotNull DBSEntity sourceTable) throws DBException {
        DBSObjectContainer target = result.getTarget();
        String tableName = names.getTargetName(sourceTable.getName());
        DBSObject existing = target.getChild(monitor, tableName);
        if (existing != null && SchemaComparer.isShadowTable(monitor, existing)) {
            // The compare leaves it out, so the source's table looks missing
            createTables.add(comment(NLS.bind(SchemaCompareMessages.script_table_name_internal, getFullName(sourceTable))));
            return;
        }
        List<DBSPartiallyRead.UnreadPart> unreadParts = SchemaComparer.readUnreadParts(monitor, sourceTable);
        if (!unreadParts.isEmpty()) {
            boolean columnsUnread = unreadParts.stream().anyMatch(part -> part.part() == DBSPartiallyRead.Part.COLUMN);
            createTables.add(comment(NLS.bind(columnsUnread ? SchemaCompareMessages.script_table_not_created_unread
                : SchemaCompareMessages.script_table_created_unread, getFullName(sourceTable), SchemaComparer.getNames(unreadParts))));
            if (columnsUnread) {
                return;
            }
        }
        List<DBSEntityAttribute> sourceColumns = SchemaComparer.getColumns(monitor, sourceTable, result.isSameDialect());
        DBEPersistAction hiddenNote = noteHiddenComputed(getFullName(sourceTable), sourceColumns);
        if (hiddenNote != null) {
            createTables.add(hiddenNote);
            return;
        }
        String unreadAttribute = getUnreadAttribute(sourceColumns);
        if (unreadAttribute != null) {
            createTables.add(noteRefused(sourceTable, unreadAttribute));
            return;
        }
        Map<String, String> versioning = null;
        if (isBetweenSQLServers()) {
            DBEPersistAction note;
            try {
                versioning = SchemaComparer.readSystemVersioning(monitor, sourceTable);
                note = getVersioningObstacle(sourceTable, versioning);
            } catch (DBException e) {
                SchemaComparer.checkRefused(monitor, e, sourceTable);
                note = noteRefused(sourceTable, SchemaComparer.getReason(e));
            }
            if (note != null) {
                createTables.add(note);
                return;
            }
        }
        Class<? extends DBSObject> tableClass = target.getPrimaryChildType(monitor);
        SQLObjectEditor<DBSEntity, DBSObject> tableManager = tableClass == null ? null : getManager(tableClass, SQLObjectEditor.class);
        SQLObjectEditor<DBSEntityAttribute, DBSEntity> columnManager = tableClass == null ? null : getColumnManager(tableClass);
        if (tableManager == null || columnManager == null || !tableManager.canCreateObject(target)) {
            createTables.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(sourceTable))));
            return;
        }
        DBECommandContext context = newContext();
        Map<String, Object> options = createOptions();
        if (result.isSameDialect()) {
            // Where the source table is (SQL Server: its partition scheme or filegroup), which the same database type names
            // alike: a table made elsewhere can't take the source's partition-aligned indexes (a clustered columnstore index
            // fails with 35316) and puts its keys and indexes without ON there
            options.put(SQLTableManager.OPTION_STORAGE_SOURCE, sourceTable);
        }
        DBPScriptObject.DDLTarget ddlTarget = addTarget(options);
        DBSEntity table = tableManager.createNewObject(monitor, context, target, null, options);
        if (!(table instanceof DBPNamedObject2 namedTable)) {
            createTables.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(sourceTable))));
            return;
        }
        namedTable.setName(getTypedName(tableName));
        List<DBEPersistAction> notes = new ArrayList<>();
        List<DBEPersistAction> missingTypes = new ArrayList<>();
        List<PendingGeneration> pending = new ArrayList<>();
        Map<String, DBSEntityAttribute> newColumns = new LinkedHashMap<>();
        for (DBSEntityAttribute sourceColumn : SchemaComparer.getColumns(monitor, sourceTable, result.isSameDialect())) {
            options.put(SQLTableColumnManager.OPTION_SOURCE_COLUMN, sourceColumn);
            DBSEntityAttribute column = columnManager.createNewObject(monitor, context, table, null, options);
            if (column == null) {
                continue;
            }
            Object missingKey = getMissingEncryptionKey(column);
            if (missingKey != null) {
                createTables.add(comment(NLS.bind(SchemaCompareMessages.script_encryption_key_missing,
                    new Object[] {getNoteName(sourceTable), missingKey, sourceColumn.getName()})));
                return;
            }
            if (!defineColumn(context, column, sourceTable, sourceColumn, notes, pending)) {
                missingTypes.add(comment(NLS.bind(SchemaCompareMessages.script_type_not_found_table,
                    new Object[] {tableName, getTargetSchemaType(sourceColumn), sourceColumn.getName()})));
            }
            DBSEntityConstraint columnCheck = checksScripted ? getColumnCheck(sourceTable, sourceColumn) : null;
            if (columnCheck != null) {
                SchemaComparer.Check check = SchemaComparer.readCheck(monitor, columnCheck);
                if (isBackslashMisread(check)) {
                    notes.add(comment(NLS.bind(SchemaCompareMessages.script_check_backslash, tableName, check.describe())));
                } else {
                    setHiddenProperty(new PropertySourceEditable(context, column, column), column, PROP_CHECK_CONDITION,
                        names.remap(check.condition()));
                }
            }
            // Not cached by its command (see newContext); the table's managers read its columns from the cache
            DBSObjectCache<? extends DBSObject, DBSEntityAttribute> cache = columnManager.getObjectsCache(column);
            if (cache != null) {
                cache.cacheObject(column);
            }
            newColumns.put(sourceColumn.getName(), column);
        }
        noteChecks(sourceTable, null, tableName, notes);
        if (!missingTypes.isEmpty()) {
            // Without the column, or with another type in it, the table would not be the source's
            createTables.addAll(missingTypes);
            return;
        }
        String qualifiedName = names.qualify(tableName);
        noteSecurityPolicies(sourceTable, notes);
        String memoryDurability = SchemaComparer.getMemoryDurability(monitor, sourceTable);
        if (memoryDurability != null && isBetweenSQLServers()) {
            createInMemory(sourceTable, versioning);
            createTables.addAll(notes);
            createTriggers(sourceTable);
            addForeignKeys(qualifiedName, sourceTable);
            return;
        }
        if (memoryDurability != null) {
            notes.add(comment(NLS.bind(SchemaComparer.DURABILITY_SCHEMA_ONLY.equals(memoryDurability)
                ? SchemaCompareMessages.script_memory_table_schema_only : SchemaCompareMessages.script_memory_table, getNoteName(sourceTable))));
        }
        List<String> rowSecurity = RowSecurity.readClauses(monitor, sourceTable);
        boolean rowSecurityInTarget = RowSecurity.readClauses(monitor, table) != null;
        if (rowSecurity != null && !rowSecurityInTarget && rowSecurity.contains(RowSecurity.ENABLE)) {
            notes.add(noteRowSecurity(sourceTable));
        }
        if (keysInCreateTable) {
            NewTable newTable = new NewTable(sourceTable, table, context, options, newColumns, notes, pending);
            defineKeys(newTable);
            newTables.put(sourceTable, newTable);
            describeNewTable(sourceTable, table, newColumns);
            createTableObjects(sourceTable, qualifiedName);
            return;
        }
        render(context, options, createTables);
        if (rowSecurity != null && rowSecurityInTarget) {
            createRowSecurity(sourceTable, qualifiedName, rowSecurity);
        }
        noteOptionsLeftOut(sourceTable, ddlTarget, createTables);
        createTables.addAll(notes);
        describeNewTable(sourceTable, table, newColumns);

        DBSEntityConstraint primaryKey = SchemaComparer.getPrimaryKey(monitor, sourceTable);
        if (primaryKey != null) {
            addNew(primaryKey, getKeyPhase(primaryKey), addKey(qualifiedName, sourceTable, primaryKey, null, CLAUSE_PRIMARY_KEY));
        }
        for (DBSEntityConstraint uniqueKey : SchemaComparer.getUniqueKeys(monitor, sourceTable)) {
            addNew(uniqueKey, getKeyPhase(uniqueKey), addKey(qualifiedName, sourceTable, uniqueKey, null, CLAUSE_UNIQUE));
        }
        if (checksScripted) {
            for (SchemaComparer.Check check : SchemaComparer.getWritableChecks(monitor, sourceTable)) {
                if (SchemaComparer.getCheckColumn(monitor, Objects.requireNonNull(check.constraint())) == null) {
                    addCheck(qualifiedName, null, sourceTable, check);
                }
            }
        }
        setAutoGenerationLater(table, pending);
        createTableObjects(sourceTable, qualifiedName);
        addForeignKeys(qualifiedName, sourceTable);
        if (versioning != null) {
            addSystemVersioning(sourceTable, qualifiedName, versioning);
        }
    }

    private void addForeignKeys(@NotNull String tableName, @NotNull DBSEntity sourceTable) throws DBException {
        for (DBSEntityAssociation foreignKey : SchemaComparer.getForeignKeys(monitor, sourceTable)) {
            if (!DBSPartiallyRead.isUnread(sourceTable, DBSPartiallyRead.Part.FOREIGN_KEY, foreignKey)) {
                addNew(foreignKey, addForeignKeys, addForeignKey(tableName, sourceTable, foreignKey));
            }
        }
    }

    /**
     * Makes a memory-optimized SQL Server table with the source's own {@code CREATE TABLE}, which has the keys, the indexes and the
     * system versioning in it: the server makes no such table without an index, and takes no {@code CREATE INDEX} for it. As one
     * statement it leaves nothing behind when the server refuses it (a database without a filegroup for such tables).
     */
    @SuppressWarnings("unchecked")
    private void createInMemory(@NotNull DBSEntity sourceTable, @Nullable Map<String, String> versioning) throws DBException {
        SQLTableManager<DBSEntity, DBSObjectContainer> sourceManager = getManager(sourceTable.getClass(), SQLTableManager.class);
        if (sourceManager == null) {
            createTables.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(sourceTable))));
            return;
        }
        Map<String, Object> options = new HashMap<>();
        options.put(DBPScriptObject.OPTION_DDL_SOURCE, true);
        options.put(DBPScriptObject.OPTION_SKIP_DROPS, true);
        options.put(DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS, true);
        DBPScriptObject.DDLTarget ddlTarget = addTarget(options);
        boolean created = false;
        for (DBEPersistAction action : sourceManager.getTableDDL(monitor, sourceTable, options)) {
            if (action.getType() == DBEPersistAction.ActionType.COMMENT) {
                createTables.add(action);
            } else if (!created) {
                // What follows are the CHECK constraints, which the script leaves to the user for every table (noteChecks)
                createTables.add(new SQLDatabasePersistAction("Create table", names.remap(action.getScript()))); //$NON-NLS-1$
                created = true;
                // The server takes no description for such a table, its columns and indexes, but does for its keys
                DBSEntityConstraint primaryKey = SchemaComparer.getPrimaryKey(monitor, sourceTable);
                if (primaryKey != null) {
                    noteDescription(primaryKey, action);
                }
                for (DBSEntityConstraint key : SchemaComparer.getUniqueKeys(monitor, sourceTable)) {
                    noteDescription(key, action);
                }
            }
        }
        noteOptionsLeftOut(sourceTable, ddlTarget, createTables);
        if (versioning != null) {
            noteHistoryIndexes(versioning);
        }
    }

    /**
     * Why a SQL Server table isn't made: it is the history of a temporal table, or a temporal table whose history the target can't
     * have where the source has it. An ordinary table in its place would keep no history. Null when it can be made.
     */
    @Nullable
    private DBEPersistAction getVersioningObstacle(@NotNull DBSEntity sourceTable, @Nullable Map<String, String> versioning) throws DBException {
        if (SchemaComparer.isHistoryTable(monitor, sourceTable)) {
            return comment(NLS.bind(SchemaCompareMessages.script_history_table, getNoteName(sourceTable)));
        }
        if (versioning == null) {
            return null;
        }
        String historyTable = versioning.get(SchemaComparer.VERSIONING_TABLE);
        if (!result.getSource().getName().equals(versioning.get(SchemaComparer.VERSIONING_SCHEMA))) {
            return comment(NLS.bind(SchemaCompareMessages.script_history_table_schema, getNoteName(sourceTable),
                versioning.get(SchemaComparer.VERSIONING_SCHEMA) + "." + historyTable)); //$NON-NLS-1$
        }
        return versioning.containsKey(SchemaComparer.VERSIONING_SYSTEM_NAMED) || result.getTarget().getChild(monitor, historyTable) == null ? null
            : comment(NLS.bind(SchemaCompareMessages.script_history_table_name, getNoteName(sourceTable), historyTable));
    }

    /**
     * Starts the versioning of a new table. The server makes the history table, with a clustered index only.
     */
    private void addSystemVersioning(
        @NotNull DBSEntity sourceTable,
        @NotNull String qualifiedName,
        @NotNull Map<String, String> versioning
    ) throws DBException {
        String historyTable = versioning.get(SchemaComparer.VERSIONING_TABLE);
        systemVersioning.add(new SQLDatabasePersistAction("Start system versioning", //$NON-NLS-1$
            "ALTER TABLE " + qualifiedName + " SET (" + SchemaComparer.getVersioningClause(versioning, //$NON-NLS-1$ //$NON-NLS-2$
                versioning.containsKey(SchemaComparer.VERSIONING_SYSTEM_NAMED) ? null
                    // The server takes no database name here
                    : DBUtils.getQuotedIdentifier(result.getTarget()) + "." + targetDataSource.getSQLDialect().getQuotedObjectName(historyTable)) + ")")); //$NON-NLS-1$ //$NON-NLS-2$
        noteHistoryIndexes(versioning);
    }

    /**
     * Says which indexes of the source's history table the new one doesn't get.
     */
    private void noteHistoryIndexes(@NotNull Map<String, String> versioning) throws DBException {
        if (result.getSource().getChild(monitor, versioning.get(SchemaComparer.VERSIONING_TABLE)) instanceof DBSTable sourceHistory) {
            List<String> indexes = new ArrayList<>();
            for (DBSTableIndex index : SchemaComparer.getIndexes(monitor, sourceHistory, sourceHistory, true)) {
                if (!SchemaComparer.isClustered(index)) {
                    indexes.add(index.getName());
                }
            }
            if (!indexes.isEmpty()) {
                systemVersioning.add(comment(NLS.bind(SchemaCompareMessages.script_history_indexes,
                    getNoteName(sourceHistory), String.join(", ", indexes)))); //$NON-NLS-1$
            }
        }
    }

    /**
     * The comment for a period column that only one of two SQL Server tables has, null for another column: the server takes both of
     * them with the period only, and drops none of them with it.
     */
    @Nullable
    private DBEPersistAction notePeriodColumn(@NotNull String tableName, @NotNull DBSObject column) throws DBException {
        Object period = isBetweenSQLServers() ? SchemaComparer.readHiddenProperty(monitor, column, SchemaComparer.PROP_PERIOD_CLAUSE) : null;
        return period == null ? null
            : comment(NLS.bind(SchemaCompareMessages.script_cannot_change_column, tableName + "." + column.getName(), period)); //$NON-NLS-1$
    }

    /**
     * Says which CHECK constraints a new table or column doesn't get. Between SQLite files it gets them. Where the script writes
     * CHECK constraints ({@link #checksScripted}) a new table gets those it can, and those of a new column are items of its table.
     * A memory-optimized table gets none.
     */
    private void noteChecks(
        @NotNull DBSEntity sourceTable,
        @Nullable DBSEntityAttribute sourceColumn,
        @NotNull String name,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        if (result.isSameDialect() && isSQLite()) {
            return;
        }
        if (sourceColumn == null && SchemaComparer.isChecksHidden(monitor, sourceTable)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_checks_unread, name)));
        }
        List<String> checks = SchemaComparer.describeChecks(monitor, sourceTable, sourceColumn,
            checksScripted && (sourceColumn != null || SchemaComparer.getMemoryDurability(monitor, sourceTable) == null));
        if (!checks.isEmpty()) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_check_not_copied, name, String.join(", ", checks)))); //$NON-NLS-1$
        }
    }

    /**
     * Makes a new table's indexes and triggers.
     */
    private void createTableObjects(@NotNull DBSEntity sourceTable, @NotNull String qualifiedName) throws DBException {
        if (sourceTable instanceof DBSTable sourceRdb) {
            for (DBSTableIndex index : SchemaComparer.getIndexes(monitor, sourceTable, sourceRdb, result.isSameDialect())) {
                noteDescription(index, addTableIndex(qualifiedName, sourceTable, index, null));
            }
        }
        createTriggers(sourceTable);
    }

    private void createTriggers(@NotNull DBSEntity sourceTable) throws DBException {
        if (sourceTable instanceof DBSTable sourceRdb) {
            for (DBSTrigger trigger : SchemaComparer.getTriggers(monitor, sourceRdb)) {
                createFromDefinition(trigger, createCode);
            }
        }
    }

    //////////////////////////////////////////////////////////
    // Row security

    /**
     * @param target null for a new policy
     */
    private record PolicyChange(@NotNull RowSecurity.Policy source, @Nullable RowSecurity.Policy target) {
    }

    private static boolean isRowSecurity(@NotNull SchemaCompareItem item) {
        return item.getKind() == SchemaCompareItem.Kind.ROW_SECURITY || item.getKind() == SchemaCompareItem.Kind.POLICY;
    }

    @NotNull
    private DBEPersistAction noteRowSecurity(@NotNull DBSEntity sourceTable) throws DBException {
        return comment(NLS.bind(SchemaCompareMessages.script_row_security_not_copied, getNoteName(sourceTable)));
    }

    /**
     * The row security of a new table: on right after the table is made, when nobody has a row of it, and its policies later. When
     * they can't be read none is written, as it isn't known which of them take rows away.
     */
    private void createRowSecurity(@NotNull DBSEntity sourceTable, @NotNull String tableName, @NotNull List<String> clauses) throws DBException {
        if (!clauses.isEmpty()) {
            createTables.add(new SQLDatabasePersistAction("Enable row security", RowSecurity.getAlterTable(tableName, clauses, true))); //$NON-NLS-1$
        }
        List<PolicyChange> changes = new ArrayList<>();
        try {
            for (RowSecurity.Policy policy : RowSecurity.readPolicies(monitor, sourceTable)) {
                changes.add(new PolicyChange(policy.remap(names), null));
            }
        } catch (DBException e) {
            SchemaComparer.checkRefused(monitor, e, sourceTable);
            restrictivePolicies.add(comment(NLS.bind(SchemaCompareMessages.script_policies_unread, getNoteName(sourceTable), SchemaComparer.getReason(e))));
            return;
        }
        writePolicies(tableName, changes);
    }

    /**
     * The selected items of a table that is on both sides.
     */
    private void changeRowSecurity(@NotNull SchemaCompareItem table) throws DBException {
        String tableName = DBUtils.getObjectFullName(requireTarget(table), DBPEvaluationContext.DDL);
        List<PolicyChange> changes = new ArrayList<>();
        for (SchemaCompareItem item : table.getChildren()) {
            if (!item.isSelected() || !isRowSecurity(item) || isSecurityPolicies(item)) {
                continue;
            }
            if (item.getKind() == SchemaCompareItem.Kind.ROW_SECURITY) {
                List<String> sourceClauses = Objects.requireNonNull(RowSecurity.readClauses(monitor, (DBSEntity) requireSource(item)));
                List<String> targetClauses = RowSecurity.readClauses(monitor, (DBSEntity) requireTarget(item));
                if (targetClauses == null) {
                    columns.add(noteRowSecurity((DBSEntity) requireSource(item)));
                    continue;
                }
                List<String> missing = new ArrayList<>(sourceClauses);
                missing.removeAll(targetClauses);
                if (!missing.isEmpty()) {
                    createTables.add(new SQLDatabasePersistAction("Enable row security", RowSecurity.getAlterTable(tableName, missing, true))); //$NON-NLS-1$
                }
                List<String> extra = new ArrayList<>(targetClauses);
                extra.removeAll(sourceClauses);
                if (!extra.isEmpty()) {
                    dropRowSecurity.add(new SQLDatabasePersistAction("Disable row security", RowSecurity.getAlterTable(tableName, extra, false))); //$NON-NLS-1$
                }
            } else if (item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
                RowSecurity.Policy policy = RowSecurity.readPolicy(monitor, requireTarget(item));
                (policy.permissive() ? dropCode : dropRowSecurity).add(
                    new SQLDatabasePersistAction("Drop policy", RowSecurity.getDropPolicy(tableName, policy.object()))); //$NON-NLS-1$
            } else {
                changes.add(new PolicyChange(RowSecurity.readPolicy(monitor, requireSource(item)).remap(names),
                    item.getTarget() == null ? null : RowSecurity.readPolicy(monitor, item.getTarget())));
            }
        }
        writePolicies(tableName, changes);
    }

    /**
     * Whether the item is about policies that the script doesn't write (SQL Server, Oracle).
     */
    private boolean isSecurityPolicies(@NotNull SchemaCompareItem item) throws DBException {
        return item.getKind() == SchemaCompareItem.Kind.ROW_SECURITY
            && (!(item.getSource() instanceof DBSEntity source) || RowSecurity.readClauses(monitor, source) == null);
    }

    /**
     * Says that a new table or view doesn't get the policies of the source. One that is off protects nothing there either.
     */
    private void noteSecurityPolicies(@NotNull DBSObject source, @NotNull List<DBEPersistAction> notes) throws DBException {
        List<SQLSecurityPolicies.Policy> policies = result.getSourcePolicies(source);
        if (policies.stream().anyMatch(SQLSecurityPolicies.Policy::enabled)) {
            notes.add(comment(result.isSameDialect()
                ? NLS.bind(SchemaCompareMessages.script_security_policies_not_written, getNoteName(source), SchemaComparer.describePolicies(policies))
                : NLS.bind(SchemaCompareMessages.script_row_security_not_copied, getNoteName(source))));
        }
    }

    /**
     * Says how the policies of a table or view that is on both sides differ.
     */
    private void changeSecurityPolicies(@NotNull SchemaCompareItem object) throws DBException {
        List<DBEPersistAction> notes = object.getKind() == SchemaCompareItem.Kind.TABLE ? columns : createCode;
        for (SchemaCompareItem item : object.getChildren()) {
            if (!item.isSelected() || !isSecurityPolicies(item)) {
                continue;
            }
            SchemaCompareItem.Difference policies = item.getDifferences().getFirst();
            if (!result.isSameDialect()) {
                noteSecurityPolicies(requireSource(item), notes);
            } else if (policies.sourceValue() == null) {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_security_policies_extra, getNoteName(requireTarget(item)), policies.targetValue())));
            } else if (policies.targetValue() == null) {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_security_policies_not_written, getNoteName(requireTarget(item)),
                    policies.sourceValue())));
            } else {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_security_policies_differ,
                    new Object[] {getNoteName(requireTarget(item)), policies.sourceValue(), policies.targetValue()})));
            }
        }
    }

    /**
     * Makes and changes the policies of a table. One whose role the target doesn't have stays out. When that is a restrictive one,
     * the permissive ones stay out too: they would show rows that the source hides.
     */
    private void writePolicies(@NotNull String tableName, @NotNull List<PolicyChange> changes) throws DBException {
        if (changes.isEmpty()) {
            return;
        }
        if (targetRoles == null) {
            targetRoles = RowSecurity.readRoleNames(monitor, result.getTarget());
        }
        String unwritten = null;
        List<PolicyChange> ordered = new ArrayList<>(changes);
        ordered.sort(Comparator.comparing(change -> change.source().permissive()));
        for (PolicyChange change : ordered) {
            RowSecurity.Policy source = change.source();
            List<DBEPersistAction> phase = source.permissive() ? permissivePolicies : restrictivePolicies;
            List<String> missingRoles = source.getMissingRoles(targetRoles);
            if (!missingRoles.isEmpty()) {
                phase.add(comment(NLS.bind(SchemaCompareMessages.script_policy_role_missing,
                    new Object[] {source.getName(), tableName, String.join(", ", missingRoles)}))); //$NON-NLS-1$
                if (!source.permissive()) {
                    unwritten = source.getName();
                }
            } else if (source.permissive() && unwritten != null) {
                phase.add(comment(NLS.bind(SchemaCompareMessages.script_policy_held, new Object[] {source.getName(), tableName, unwritten})));
            } else if (change.target() == null) {
                phase.add(new SQLDatabasePersistAction("Create policy", RowSecurity.getCreatePolicy(tableName, source))); //$NON-NLS-1$
            } else {
                // Complex: a block with its own delimiters
                phase.add(new SQLDatabasePersistAction("Change policy", RowSecurity.getChangePolicy(tableName, source, change.target()), true)); //$NON-NLS-1$
            }
        }
    }

    //////////////////////////////////////////////////////////
    // Keys in CREATE TABLE (a target without ALTER TABLE for them)

    /**
     * Makes the source table's primary and unique keys on a new table, in its command context: the table's manager writes
     * them into CREATE TABLE. A comment for a key the target has no manager for.
     */
    private void defineKeys(@NotNull NewTable newTable) throws DBException {
        List<DBSEntityConstraint> keys = new ArrayList<>();
        DBSEntityConstraint primaryKey = SchemaComparer.getPrimaryKey(monitor, newTable.sourceTable());
        if (primaryKey != null) {
            keys.add(primaryKey);
        }
        keys.addAll(SchemaComparer.getUniqueKeys(monitor, newTable.sourceTable()));
        SQLObjectEditor<DBSEntityConstraint, ?> keyManager = getChildManager(newTable.table(), DBSEntityConstraint.class);
        boolean canCreate = keyManager != null && keyManager.canCreateObject(newTable.table());
        Set<String> usedNames = new HashSet<>();
        for (DBSEntityConstraint key : keys) {
            List<DBSEntityAttribute> columns = findColumns(newTable.columns(), SchemaComparer.getColumnNames(monitor, key));
            if (!canCreate || columns.isEmpty()) {
                newTable.notes().add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getNoteName(key))));
                continue;
            }
            boolean primary = key == primaryKey;
            SQLCreateTableKeys.createKey(monitor, newTable.context(), keyManager, newTable.table(),
                primary ? DBSEntityConstraintType.PRIMARY_KEY : DBSEntityConstraintType.UNIQUE_KEY,
                getTypedName(getNewKeyName(newTable, key, primary ? SUFFIX_PRIMARY_KEY : SUFFIX_UNIQUE_KEY, usedNames)),
                columns, newTable.options());
        }
    }

    /**
     * Makes the foreign keys of the new tables and renders the tables, a referenced table before the ones that reference
     * it. A foreign key to a table made later (tables that reference each other) only where the database takes it
     * ({@link #DIALECT_SQLITE}); a comment for one that can't be made.
     */
    private void finishNewTables() throws DBException {
        List<NewTable> ordered = new ArrayList<>();
        Set<DBSEntity> visited = new HashSet<>();
        for (NewTable newTable : newTables.values()) {
            orderNewTable(newTable, visited, ordered);
        }
        Set<DBSEntity> made = new HashSet<>();
        for (NewTable newTable : ordered) {
            made.add(newTable.sourceTable());
            Set<String> usedNames = new HashSet<>();
            for (DBSEntityAssociation key : SchemaComparer.getForeignKeys(monitor, newTable.sourceTable())) {
                if (DBSPartiallyRead.isUnread(newTable.sourceTable(), DBSPartiallyRead.Part.FOREIGN_KEY, key)) {
                    continue;
                }
                boolean later = newTables.containsKey(key.getAssociatedEntity()) && !made.contains(key.getAssociatedEntity());
                if (later && !isSQLite() || !defineForeignKey(newTable, key, usedNames)) {
                    newTable.notes().add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getNoteName(key))));
                }
            }
            render(newTable.context(), newTable.options(), createTables);
            createTables.addAll(newTable.notes());
            setAutoGenerationLater(newTable.table(), newTable.pending());
        }
    }

    private void orderNewTable(@NotNull NewTable newTable, @NotNull Set<DBSEntity> visited, @NotNull List<NewTable> ordered) throws DBException {
        if (!visited.add(newTable.sourceTable())) {
            return;
        }
        for (DBSEntityAssociation key : SchemaComparer.getForeignKeys(monitor, newTable.sourceTable())) {
            NewTable referenced = newTables.get(key.getAssociatedEntity());
            if (referenced != null) {
                orderNewTable(referenced, visited, ordered);
            }
        }
        ordered.add(newTable);
    }

    /**
     * Makes a source foreign key on a new table, in its command context. False when the target has no manager for it, or
     * when the referenced table, a column or the referenced key is not in the target and not made by this script: SQLite
     * takes a foreign key to columns without a unique key and then refuses the changes of both tables ("foreign key
     * mismatch") while foreign keys are enforced.
     */
    private boolean defineForeignKey(
        @NotNull NewTable newTable,
        @NotNull DBSEntityAssociation key,
        @NotNull Set<String> usedNames
    ) throws DBException {
        DBSEntity referenced = key.getAssociatedEntity();
        NewTable newReferenced = newTables.get(referenced);
        DBSEntity targetReferenced = newReferenced != null ? newReferenced.table() : referenced == null ? null : result.getTargetTable(referenced);
        if (targetReferenced == null) {
            return false;
        }
        Map<String, DBSEntityAttribute> referencedColumns;
        if (newReferenced != null) {
            referencedColumns = newReferenced.columns();
        } else {
            referencedColumns = new LinkedHashMap<>();
            for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, targetReferenced)) {
                referencedColumns.put(column.getName(), column);
            }
            Set<String> referencedNames = toLowerCase(SchemaComparer.getReferencedColumnNames(monitor, key));
            if (!hasUniqueKey(targetReferenced, referencedNames) && !isUniqueIndexMade(referenced, referencedNames)) {
                return false;
            }
        }
        List<DBSEntityAttribute> ownColumns = findColumns(newTable.columns(), SchemaComparer.getColumnNames(monitor, key));
        List<DBSEntityAttribute> refColumns = findColumns(referencedColumns, SchemaComparer.getReferencedColumnNames(monitor, key));
        SQLObjectEditor<DBSTableForeignKey, ?> keyManager = getChildManager(newTable.table(), DBSTableForeignKey.class);
        if (ownColumns.isEmpty() || ownColumns.size() != refColumns.size()
            || keyManager == null || !keyManager.canCreateObject(newTable.table())) {
            return false;
        }
        // The databases without ALTER TABLE for keys are all of the generic model
        if (!(keyManager.createNewObject(monitor, newTable.context(), newTable.table(), null, newTable.options())
            instanceof GenericTableForeignKey foreignKey)) {
            throw new DBException("Foreign key columns can't be set for " + newTable.table().getClass().getName());
        }
        foreignKey.setName(getTypedName(getNewKeyName(newTable, key, SUFFIX_FOREIGN_KEY, usedNames)));
        foreignKey.setReferencedConstraint(new ReferencedColumns(targetReferenced, refColumns));
        if (key instanceof DBSTableForeignKey sourceKey) {
            foreignKey.setDeleteRule(sourceKey.getDeleteRule());
            foreignKey.setUpdateRule(sourceKey.getUpdateRule());
        }
        for (int i = 0; i < ownColumns.size(); i++) {
            foreignKey.addColumn(new GenericTableForeignKeyColumnTable(
                foreignKey, (GenericTableColumn) ownColumns.get(i), i, (GenericTableColumn) refColumns.get(i)));
        }
        return true;
    }

    /**
     * Whether the selected items make a unique index with these columns (in lower case) on the source table's target.
     */
    private boolean isUniqueIndexMade(@NotNull DBSEntity sourceTable, @NotNull Set<String> columns) throws DBException {
        for (SchemaCompareItem item : result.getItems()) {
            if (item.getSource() != sourceTable) {
                continue;
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.isSelected() && child.getKind() == SchemaCompareItem.Kind.INDEX && child.getSource() instanceof DBSTableIndex index
                    && index.isUnique() && toLowerCase(SchemaComparer.getColumnNames(monitor, index)).equals(columns)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isSQLite() {
        return DIALECT_SQLITE.equals(targetDataSource.getSQLDialect().getDialectId());
    }

    /**
     * Whether SQLite's manager writes the column's auto-generation with the source's stored definition: a generated column
     * always, AUTOINCREMENT only in a new table, for which {@code table} is the source's own.
     */
    private boolean isAutoGenerationStored(@NotNull DBSEntity table, @NotNull DBSEntityAttribute sourceColumn) {
        return isSQLite() && result.isSameDialect() && sourceColumn.isAutoGenerated()
            && (table == sourceColumn.getParentObject() || sourceColumn instanceof GenericTableColumn column && !column.isAutoIncrement());
    }

    /**
     * The columns by their source names (else ignoring case) in this order; empty when one is not there.
     */
    @NotNull
    private static List<DBSEntityAttribute> findColumns(@NotNull Map<String, DBSEntityAttribute> columns, @NotNull List<String> sourceNames) {
        List<DBSEntityAttribute> found = new ArrayList<>();
        for (String name : sourceNames) {
            DBSEntityAttribute column = columns.get(name);
            if (column == null) {
                column = columns.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse(null);
            }
            if (column == null) {
                return List.of();
            }
            found.add(column);
        }
        return found;
    }

    /**
     * The name of a key made in CREATE TABLE: the source's where {@link #appendConstraintName} keeps it, else one made from
     * the table's name, as the managers always write a name.
     */
    @NotNull
    private String getNewKeyName(
        @NotNull NewTable newTable,
        @NotNull DBSEntityConstraint key,
        @NotNull String suffix,
        @NotNull Set<String> usedNames
    ) {
        if (result.isSameDialect() && !CommonUtils.isEmpty(key.getName()) && isDeclaredName(newTable.sourceTable(), key.getName())) {
            usedNames.add(key.getName().toLowerCase(Locale.ROOT));
            return key.getName();
        }
        String baseName = names.getTargetName(newTable.sourceTable().getName()) + suffix;
        String name = baseName;
        for (int i = 2; !usedNames.add(name.toLowerCase(Locale.ROOT)); i++) {
            name = baseName + i;
        }
        return name;
    }

    /**
     * The manager of a new table's children of this type (among its manager's child types), or null.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    private <T extends DBSObject> SQLObjectEditor<T, ?> getChildManager(@NotNull DBSEntity table, @NotNull Class<T> childType) {
        DBEStructEditor<?> tableManager = getManager(table.getClass(), DBEStructEditor.class);
        Class<? extends T> childClass = tableManager == null ? null : BeanUtils.findAssignableType(tableManager.getChildTypes(), childType);
        return childClass == null ? null : getManager(childClass, SQLObjectEditor.class);
    }

    private void addColumn(@NotNull DBSEntity targetTable, @NotNull DBSEntityAttribute sourceColumn) throws DBException {
        SQLObjectEditor<DBSEntityAttribute, DBSEntity> columnManager = getColumnManager(targetTable.getClass());
        if (columnManager == null || !columnManager.canCreateObject(targetTable)) {
            columns.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getNoteName(sourceColumn))));
            return;
        }
        DBEPersistAction periodNote = notePeriodColumn(targetTable.getName(), sourceColumn);
        if (periodNote != null) {
            columns.add(periodNote);
            return;
        }
        if (isSQLite() && sourceColumn.isRequired() && !isAutoGenerationStored(targetTable, sourceColumn) && getTargetDefault(targetTable, sourceColumn, new ArrayList<>()) == null) {
            columns.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getNoteName(sourceColumn))));
            return;
        }
        DBEPersistAction hiddenNote = noteHiddenComputed(targetTable.getName() + "." + sourceColumn.getName(), List.of(sourceColumn)); //$NON-NLS-1$
        if (hiddenNote != null) {
            columns.add(hiddenNote);
            return;
        }
        String unreadAttribute = getUnreadAttribute(List.of(sourceColumn));
        if (unreadAttribute != null) {
            columns.add(noteRefused(sourceColumn, unreadAttribute));
            return;
        }
        if (isColumnSet(sourceColumn)) {
            List<String> refused = getTableCompression(targetTable);
            for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, targetTable)) {
                if (isSet(column, SchemaComparer.PROP_SPARSE) && !isColumnDropped(column)) {
                    refused.add(SchemaComparer.CLAUSE_SPARSE + " " + column.getName()); //$NON-NLS-1$
                }
            }
            if (!refused.isEmpty()) {
                columns.add(comment(NLS.bind(SchemaCompareMessages.script_column_not_added,
                    targetTable.getName() + "." + sourceColumn.getName(), String.join(", ", refused)))); //$NON-NLS-1$ //$NON-NLS-2$
                return;
            }
        }
        DBECommandContext context = newContext();
        Map<String, Object> options = createOptions();
        options.put(SQLTableColumnManager.OPTION_SOURCE_COLUMN, sourceColumn);
        if (result.isSameDialect()) {
            options.put(SQLTableManager.OPTION_STORAGE_SOURCE, sourceColumn.getParentObject());
        }
        DBSEntityAttribute column = columnManager.createNewObject(monitor, context, targetTable, null, options);
        if (column == null) {
            return;
        }
        List<DBEPersistAction> notes = new ArrayList<>();
        List<PendingGeneration> pending = new ArrayList<>();
        Object missingKey = getMissingEncryptionKey(column);
        if (missingKey != null) {
            columns.add(comment(NLS.bind(SchemaCompareMessages.script_encryption_key_missing,
                new Object[] {targetTable.getName() + "." + sourceColumn.getName(), missingKey, sourceColumn.getName()}))); //$NON-NLS-1$
            return;
        }
        if (!defineColumn(context, column, targetTable, sourceColumn, notes, pending)) {
            columns.add(comment(NLS.bind(SchemaCompareMessages.script_type_not_found,
                targetTable.getName() + "." + sourceColumn.getName(), getTargetSchemaType(sourceColumn)))); //$NON-NLS-1$
            return;
        }
        noteChecks(sourceColumn.getParentObject(), sourceColumn, targetTable.getName() + "." + column.getName(), notes); //$NON-NLS-1$
        limitNewAttributes(context, column, targetTable, notes);
        // After the other columns are added and changed: the expression may read them
        boolean generated = isGeneratedCopy(sourceColumn);
        List<DBEPersistAction> phase = generated ? generatedColumns : columns;
        if (generated && !isSQLite() && ((DBSAttributeGenerated) sourceColumn).isGenerationStored(monitor)) {
            phase.add(comment(NLS.bind(SchemaCompareMessages.script_stored_column_added, targetTable.getName() + "." + column.getName()))); //$NON-NLS-1$
        }
        render(context, options, phase);
        phase.addAll(notes);
        addedColumns.put(sourceColumn, column);
        describeNew(targetTable, column, sourceColumn);
        setAutoGenerationLater(targetTable, pending);
    }

    /**
     * Whether a new column gets the expression of this one: in the same database type only.
     */
    private boolean isGeneratedCopy(@NotNull DBSEntityAttribute sourceColumn) throws DBException {
        return result.isSameDialect() && sourceColumn instanceof DBSAttributeGenerated generated && generated.getGenerationExpression(monitor) != null;
    }

    /**
     * Sets a new column like the source column: name, type, NOT NULL, default and auto-generation (some of it pending,
     * see {@link #defineAutoGeneration}). False, and nothing more set, when the source's user type is not in the target.
     */
    private boolean defineColumn(
        @NotNull DBECommandContext context,
        @NotNull DBSEntityAttribute column,
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull List<DBEPersistAction> notes,
        @NotNull List<PendingGeneration> pending
    ) throws DBException {
        if (!(column instanceof DBPNamedObject2 namedColumn)) {
            throw new DBException("Column name can't be set for " + column.getClass().getName());
        }
        namedColumn.setName(getTypedName(names.getTargetName(sourceColumn.getName())));
        String fullType = getTargetType(sourceColumn);
        String schemaType = getTargetSchemaType(sourceColumn);
        if (schemaType != null && !setUserType(column, fullType, schemaType)) {
            return false;
        }
        boolean modifiersSet = false;
        if (schemaType != null) {
            modifiersSet = column instanceof DBSTypedObjectExt3 && fullType.contains("("); //$NON-NLS-1$
        } else if (column instanceof DBSTypedObjectExt3 typed3) {
            typed3.setFullTypeName(fullType);
            modifiersSet = fullType.contains("("); //$NON-NLS-1$
        } else if (column instanceof DBSTypedObjectExt2 typed2) {
            typed2.setTypeName(SQLUtils.stripColumnTypeModifiers(fullType));
        }
        if (column instanceof DBSTypedObjectExt2 typed2) {
            if (!modifiersSet) {
                DBStructUtils.copyDigits(sourceColumn, sourceColumn.getMaxLength(), typed2);
            }
            typed2.setRequired(isRequired(sourceColumn));
            noteNullInKey(table, sourceColumn, notes);
        }
        defineCollation(column, table, sourceColumn, notes);
        String defaultValue = getTargetDefault(table, sourceColumn, notes);
        resolveDefaultOnNull(table, sourceColumn, column, notes);
        if (defaultValue != null) {
            setProperty(new PropertySourceEditable(context, column, column), column, PROP_DEFAULT_VALUE, defaultValue);
        }
        if (column instanceof DBSAttributeGenerated generated && isGeneratedCopy(sourceColumn)) {
            DBSAttributeGenerated source = (DBSAttributeGenerated) sourceColumn;
            generated.setGeneration(names.remap(CommonUtils.notEmpty(source.getGenerationExpression(monitor))), source.isGenerationStored(monitor));
            if (isMariaDB(targetDataSource) && isRequired(sourceColumn) && column instanceof DBSTypedObjectExt2 typed2) {
                // MariaDB takes no NOT NULL for a generated column, MySQL does
                typed2.setRequired(false);
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_column,
                    table.getName() + "." + sourceColumn.getName(), CLAUSE_NOT_NULL))); //$NON-NLS-1$
            }
        }
        String onUpdate = SchemaComparer.readOnUpdate(monitor, sourceColumn);
        if (onUpdate != null) {
            if (result.isSameDialect()) {
                setOnUpdate(new PropertySourceEditable(context, column, column), column, onUpdate);
            } else {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_on_update_not_copied,
                    table.getName() + "." + sourceColumn.getName(), CLAUSE_ON_UPDATE.strip() + " " + onUpdate))); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        if (SchemaComparer.isInvisible(monitor, sourceColumn)) {
            if (result.isSameDialect()) {
                setInvisible(new PropertySourceEditable(context, column, column), column, true);
            } else {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_invisible_not_copied,
                    table.getName() + "." + sourceColumn.getName()))); //$NON-NLS-1$
            }
        }
        if (!result.isSameDialect() && DIALECT_SQLSERVER.equals(sourceColumn.getDataSource().getSQLDialect().getDialectId())) {
            noteNotCopied(table.getName() + "." + sourceColumn.getName(), sourceColumn, //$NON-NLS-1$
                SchemaComparer.PROP_MASKING_FUNCTION, SchemaCompareMessages.script_mask_not_copied, notes);
            noteNotCopied(table.getName() + "." + sourceColumn.getName(), sourceColumn, //$NON-NLS-1$
                SchemaComparer.PROP_ENCRYPTION, SchemaCompareMessages.script_encryption_not_copied, notes);
        }
        String description = isDescribedInDeclaration(column) ? readNewDescription(sourceColumn) : null;
        if (description != null) {
            setDescription(new PropertySourceEditable(context, column, column), column, description);
        }
        defineAutoGeneration(context, column, table, sourceColumn, notes, pending);
        return true;
    }

    /**
     * Says that the target shows the values that the source masks or encrypts (SQL Server).
     */
    private void noteNotCopied(
        @NotNull String name,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull String property,
        @NotNull String message,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        Object value;
        try {
            value = SchemaComparer.readHiddenProperty(monitor, sourceColumn, property);
        } catch (DBException e) {
            SchemaComparer.checkRefused(monitor, e, sourceColumn);
            value = SchemaComparer.getReason(e);
        }
        if (value != null) {
            notes.add(comment(NLS.bind(message, name, value)));
        }
    }

    /**
     * The comment for computed columns whose expression SQL Server doesn't show to the login, or null: without it they would be made
     * as ordinary columns. Another database type gets an ordinary column anyway ({@link #defineAutoGeneration}).
     */
    @Nullable
    private DBEPersistAction noteHiddenComputed(@NotNull String name, @NotNull List<? extends DBSEntityAttribute> sourceColumns) throws DBException {
        List<String> hidden = new ArrayList<>();
        for (DBSEntityAttribute sourceColumn : sourceColumns) {
            if (result.isSameDialect() && isComputedHidden(sourceColumn)) {
                hidden.add(sourceColumn.getName());
            }
        }
        return hidden.isEmpty() ? null
            : comment(NLS.bind(SchemaCompareMessages.script_table_not_created_unread, name, String.join(", ", hidden))); //$NON-NLS-1$
    }

    private boolean isComputedHidden(@NotNull DBSEntityAttribute column) throws DBException {
        return SchemaComparer.CLAUSE_COMPUTED.equals(SchemaComparer.getHiddenDefinition(monitor, column));
    }

    /**
     * Why a new SQL Server column can't be like the source's: made without its mask or its encryption, it would show the values.
     */
    @Nullable
    private String getUnreadAttribute(@NotNull List<? extends DBSEntityAttribute> sourceColumns) throws DBException {
        if (isBetweenSQLServers()) {
            for (DBSEntityAttribute sourceColumn : sourceColumns) {
                try {
                    SchemaComparer.readHiddenProperty(monitor, sourceColumn, SchemaComparer.PROP_MASKING_FUNCTION);
                    SchemaComparer.readHiddenProperty(monitor, sourceColumn, SchemaComparer.PROP_ENCRYPTION);
                } catch (DBException e) {
                    SchemaComparer.checkRefused(monitor, e, sourceColumn);
                    return SchemaComparer.getReason(e);
                }
            }
        }
        return null;
    }

    /**
     * The key that a new SQL Server column needs and the target database doesn't have, or null.
     */
    @Nullable
    private Object getMissingEncryptionKey(@NotNull DBSEntityAttribute column) throws DBException {
        return isBetweenSQLServers() ? SchemaComparer.readHiddenProperty(monitor, column, SchemaComparer.PROP_MISSING_ENCRYPTION_KEY) : null;
    }

    private boolean isBetweenSQLServers() {
        return result.isSameDialect() && DIALECT_SQLSERVER.equals(targetDataSource.getSQLDialect().getDialectId());
    }

    private boolean isColumnSet(@NotNull DBSObject column) throws DBException {
        return isBetweenSQLServers() && isSet(column, SchemaComparer.PROP_COLUMN_SET);
    }

    /**
     * Whether the table has a column set, in which SQL Server takes no sparse column with a mask.
     */
    private boolean hasColumnSet(@NotNull DBSEntity table) throws DBException {
        for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, table)) {
            if (isSet(column, SchemaComparer.PROP_COLUMN_SET) && !isColumnDropped(column)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the script drops the column, which it does before it changes and adds columns.
     */
    private boolean isColumnDropped(@NotNull DBSEntityAttribute column) {
        return result.getItems().stream().filter(SchemaScriptGenerator::isScripted).flatMap(item -> item.getChildren().stream())
            .anyMatch(child -> child.getTarget() == column && child.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET && isScripted(child));
    }

    private boolean isSet(@NotNull DBSObject column, @NotNull String property) throws DBException {
        return Boolean.TRUE.equals(SchemaComparer.readHiddenProperty(monitor, column, property));
    }

    /**
     * How SQL Server compresses the table or an index of it, which can't be together with a sparse column.
     */
    @NotNull
    private List<String> getTableCompression(@NotNull DBSEntity table) throws DBException {
        List<String> refused = new ArrayList<>();
        List<DBSEntityAttribute> tableColumns = SchemaComparer.getColumns(monitor, table);
        if (!tableColumns.isEmpty()) {
            // Each column says it
            for (String compression : SchemaComparer.getAlterObstacles(monitor, tableColumns.get(0)).getOrDefault(OBSTACLE_DATA_COMPRESSION, List.of())) {
                refused.add(OBSTACLE_DATA_COMPRESSION + " " + compression); //$NON-NLS-1$
            }
        }
        return refused;
    }

    /**
     * The table's other column that is ROWGUIDCOL, of which there is one at most.
     */
    @Nullable
    private String getOtherRowGuidCol(@NotNull DBSEntity table, @NotNull DBSEntityAttribute column) throws DBException {
        for (DBSEntityAttribute other : SchemaComparer.getColumns(monitor, table)) {
            if (other != column && isSet(other, SchemaComparer.PROP_ROW_GUID_COL) && !isColumnDropped(other)) {
                return SchemaComparer.CLAUSE_ROW_GUID_COL + " " + other.getName(); //$NON-NLS-1$
            }
        }
        return null;
    }

    /**
     * Takes SPARSE and ROWGUIDCOL from a new column of an existing SQL Server table that can't have one, with a comment.
     */
    private void limitNewAttributes(
        @NotNull DBECommandContext context,
        @NotNull DBSEntityAttribute column,
        @NotNull DBSEntity table,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        if (!isBetweenSQLServers()) {
            return;
        }
        String name = table.getName() + "." + column.getName(); //$NON-NLS-1$
        PropertySourceEditable properties = new PropertySourceEditable(context, column, column);
        if (isSet(column, SchemaComparer.PROP_SPARSE)) {
            List<String> refused = getTableCompression(table);
            if (SchemaComparer.readHiddenProperty(monitor, column, SchemaComparer.PROP_MASKING_FUNCTION) != null && hasColumnSet(table)) {
                refused.add(SchemaComparer.CLAUSE_COLUMN_SET);
            }
            if (!refused.isEmpty()) {
                setHiddenProperty(properties, column, SchemaComparer.PROP_SPARSE, false);
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_attribute_not_copied,
                    new Object[] {name, SchemaComparer.CLAUSE_SPARSE, String.join(", ", refused)}))); //$NON-NLS-1$
            }
        }
        if (isSet(column, SchemaComparer.PROP_ROW_GUID_COL)) {
            String other = getOtherRowGuidCol(table, column);
            if (other != null) {
                setHiddenProperty(properties, column, SchemaComparer.PROP_ROW_GUID_COL, false);
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_attribute_not_copied,
                    new Object[] {name, SchemaComparer.CLAUSE_ROW_GUID_COL, other})));
            }
        }
    }

    /**
     * Gives a new column the source column's collation. A note when the target doesn't have it, and one for each table
     * between database types: their collations have other names, so its text columns keep the target's default.
     */
    private void defineCollation(
        @NotNull DBSEntityAttribute column,
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull List<DBEPersistAction> notes
    ) {
        if (!result.isSameDialect()) {
            if (sourceColumn.getDataKind() == DBPDataKind.STRING && tablesOfDefaultCollation.add(table)) {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_collation_target_default, table.getName())));
            }
            return;
        }
        String collation = SchemaComparer.getCollationName(sourceColumn);
        if (collation == null || !(column instanceof DBSAttributeCollation collated)) {
            return;
        }
        DBSCollationProvider provider = result.getTarget() instanceof DBSCollationProvider container
            ? container : DBUtils.getParentOfType(DBSCollationProvider.class, result.getTarget());
        if (provider != null && collation.equalsIgnoreCase(provider.getDefaultCollation())) {
            return;
        }
        if (provider == null || provider.isCollationSupported(monitor, collation)) {
            collated.setCollationName(collation);
        }
        String found = collated.getCollationName();
        if (collation.equalsIgnoreCase(found)) {
            return;
        }
        String name = table.getName() + "." + sourceColumn.getName(); //$NON-NLS-1$
        notes.add(comment(found == null
            ? NLS.bind(SchemaCompareMessages.script_collation_not_found_default, name, collation)
            : NLS.bind(SchemaCompareMessages.script_collation_not_found, new Object[] {name, collation, found})));
    }

    /**
     * Sets a source column's user type (schema mapped) on a new column, the way its other types are set, and tells
     * whether the driver found that type in the target. A driver that doesn't find it keeps the column's type, or
     * fails, or makes a type up from the name, so the type the column ends with is what counts.
     */
    private boolean setUserType(@NotNull DBSEntityAttribute column, @NotNull String fullType, @NotNull String schemaType) {
        try {
            if (column instanceof DBSTypedObjectExt3 typed3) {
                typed3.setFullTypeName(fullType);
            } else if (column instanceof DBSTypedObjectExt2 typed2) {
                typed2.setTypeName(SQLUtils.stripColumnTypeModifiers(fullType));
            } else {
                return false;
            }
        } catch (DBException e) {
            log.debug("Type " + fullType + " not set on a new column", e); //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        return SchemaComparer.isSameSchemaType(targetDataSource, schemaType, SchemaComparer.getSchemaTypeName(column));
    }

    /**
     * Whether the type of the source's column has values that only its server writes: rowversion of SQL Server.
     */
    private static boolean isServerWritten(@NotNull DBSEntityAttribute sourceColumn) {
        return sourceColumn.getDataSource().getSQLDialect() instanceof SQLDataTypeConverter converter && converter.getCopiedType(sourceColumn) != null;
    }

    /**
     * Sets a new column's auto-generation like the source column's. A property the driver can change on a saved column
     * too waits until the table's keys exist ({@link #setAutoGenerationLater}): MySQL takes AUTO_INCREMENT only on a key
     * column (1075), and this script adds the keys after CREATE TABLE. A property only a new column takes goes into its
     * CREATE (SQL Server IDENTITY, PostgreSQL and Oracle GENERATED … AS IDENTITY). In the same database type the
     * identity's first value and step go with it ({@link SchemaComparer#AUTO_GENERATION_OPTION_PROPERTIES}).
     */
    private void defineAutoGeneration(
        @NotNull DBECommandContext context,
        @NotNull DBSEntityAttribute column,
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull List<DBEPersistAction> notes,
        @NotNull List<PendingGeneration> pending
    ) throws DBException {
        String computed = result.isSameDialect() ? null
            : isComputedHidden(sourceColumn) ? SchemaCompareMessages.script_expression_unread : SchemaComparer.getComputedExpression(monitor, sourceColumn);
        if (computed != null) {
            // Not an identity, and the expression is in the source's SQL
            notes.add(noteComputed(table.getName() + "." + sourceColumn.getName(), computed)); //$NON-NLS-1$
            return;
        }
        if (!result.isSameDialect() && isServerWritten(sourceColumn)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_column_server_written, table.getName() + "." + sourceColumn.getName(), //$NON-NLS-1$
                sourceColumn.getFullTypeName())));
            return;
        }
        PropertySourceEditable properties = new PropertySourceEditable(context, column, column);
        ObjectPropertyDescriptor property = getAutoGenerationProperty(properties);
        Object value = property == null ? NOT_WRITABLE : getAutoGenerationValue(property, sourceColumn);
        if (value == null || Boolean.FALSE.equals(value)) {
            // A new column is not generated unless told so (a PostgreSQL serial column is made by its type and default,
            // and its identity property can't be set: the type is not an integer type)
            return;
        }
        if (value == NOT_WRITABLE || !property.isEditable(column)) {
            if (SchemaComparer.isIdentity(monitor, sourceColumn) && !isAutoGenerationStored(table, sourceColumn)) {
                notes.add(noteNotGenerated(properties, sourceColumn, column, table.getName() + "." + sourceColumn.getName())); //$NON-NLS-1$
            }
            return;
        }
        if (isUpdatable(property, column)) {
            if (lacksAutoIncrementKey(sourceColumn, null)) {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_auto_increment_no_key, table.getName() + "." + sourceColumn.getName()))); //$NON-NLS-1$
                return;
            }
            pending.add(new PendingGeneration(column, property.getId(), value));
        } else {
            properties.setPropertyValue(monitor, column, property, value);
        }
        if (!result.isSameDialect() && isIdentityOnNull(sourceColumn)
            && !DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId())) {
            // AUTO_INCREMENT gives a number in place of NULL by itself
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_on_update_not_copied,
                table.getName() + "." + sourceColumn.getName(), CLAUSE_ON_NULL))); //$NON-NLS-1$
        }
        if (!result.isSameDialect() && SchemaComparer.isNarrowedIdentity(result.getTarget(), sourceColumn)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_identity_narrowed, table.getName() + "." + sourceColumn.getName(), //$NON-NLS-1$
                sourceColumn.getFullTypeName())));
        }
        if (result.isSameDialect()) {
            // The first value and the step (SQL Server IDENTITY(seed, increment)): the driver's own properties
            for (Map.Entry<String, Object> option : SchemaComparer.readAutoGenerationOptions(monitor, sourceColumn).entrySet()) {
                ObjectPropertyDescriptor optionProperty = SchemaComparer.findHiddenProperty(properties, column, option.getKey());
                if (optionProperty != null && optionProperty.isEditable(column)) {
                    properties.setPropertyValue(monitor, column, optionProperty, option.getValue());
                }
            }
        }
    }

    /**
     * Whether the target column is NOT NULL: like the source's, and for another database type each column of the primary key.
     */
    private boolean isRequired(@NotNull DBSEntityAttribute sourceColumn) throws DBException {
        return sourceColumn.isRequired() || !result.isSameDialect() && SchemaComparer.isPrimaryKeyColumn(monitor, sourceColumn);
    }

    /**
     * Says that the target refuses rows the source can have: those with NULL in a key column.
     */
    private void noteNullInKey(
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        if (!result.isSameDialect() && SchemaComparer.isNullInKey(monitor, sourceColumn)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_key_column_null, table.getName() + "." + sourceColumn.getName()))); //$NON-NLS-1$
        }
    }

    /**
     * Says that the target has only an ordinary column for a column the source computes.
     */
    @NotNull
    private DBEPersistAction noteComputed(@NotNull String column, @NotNull String expression) {
        return comment(NLS.bind(SchemaCompareMessages.script_column_computed, column, expression.replaceAll("\\s+", " "))); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The column's auto-generation property (the first of {@link SchemaComparer#AUTO_GENERATION_PROPERTIES} its class
     * has, editable or not), or null.
     */
    @Nullable
    private static ObjectPropertyDescriptor getAutoGenerationProperty(@NotNull PropertySourceEditable properties) {
        if (properties.getProperties().length == 0) {
            properties.collectProperties();
        }
        for (String id : SchemaComparer.AUTO_GENERATION_PROPERTIES) {
            if (properties.getProperty(id) instanceof ObjectPropertyDescriptor property) {
                return property;
            }
        }
        return null;
    }

    /**
     * The value a target auto-generation property gets for the source column: in the same database type the source's
     * own value of the same property; between types yes or no for a boolean property, and for a kind (an enum) the
     * "by default" kind if there is one, as it still takes explicit values like MySQL AUTO_INCREMENT does (PostgreSQL
     * GENERATED BY DEFAULT), or null for no identity. {@link #NOT_WRITABLE} for a property of another type.
     */
    @Nullable
    private Object getAutoGenerationValue(@NotNull ObjectPropertyDescriptor property, @NotNull DBSEntityAttribute sourceColumn)
        throws DBException {
        if (result.isSameDialect()) {
            return SchemaComparer.readAutoGeneration(monitor, sourceColumn);
        }
        boolean identity = SchemaComparer.isIdentity(monitor, sourceColumn);
        Class<?> type = property.getDataType();
        if (type == Boolean.class || type == boolean.class) {
            return identity;
        }
        if (type.isEnum()) {
            Object[] kinds = type.getEnumConstants();
            if (!identity) {
                return null;
            }
            for (Object kind : kinds) {
                if (((Enum<?>) kind).name().contains("DEFAULT")) { //$NON-NLS-1$
                    return kind;
                }
            }
            return kinds.length > 0 ? kinds[0] : NOT_WRITABLE;
        }
        return NOT_WRITABLE;
    }

    /**
     * Whether the identity gives a number in place of a given NULL too (Oracle {@code BY DEFAULT ON NULL}).
     */
    private boolean isIdentityOnNull(@NotNull DBSEntityAttribute sourceColumn) throws DBException {
        return SchemaComparer.readAutoGeneration(monitor, sourceColumn) instanceof Enum<?> kind && kind.name().endsWith("_ON_NULL"); //$NON-NLS-1$
    }

    /**
     * The note for a column that stays without auto-generation. A driver hides its identity property on a server that has no
     * identity columns (Oracle before 12.1): there is nothing to set by hand then.
     */
    @NotNull
    private DBEPersistAction noteNotGenerated(
        @NotNull PropertySourceEditable properties,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute column,
        @NotNull String name
    ) throws DBException {
        String id = SchemaComparer.AUTO_GENERATION_PROPERTIES.getFirst();
        boolean lacking = properties.getProperty(id) == null && SchemaComparer.findHiddenProperty(null, column, id) != null;
        return comment(lacking ? NLS.bind(SchemaCompareMessages.script_on_update_not_copied, name,
            isIdentityOnNull(sourceColumn) ? CLAUSE_IDENTITY_ON_NULL : CLAUSE_IDENTITY)
            : NLS.bind(SchemaCompareMessages.script_auto_generated_not_set, name));
    }

    /**
     * Whether the driver changes the property on a saved column too, asked of the new column as if it were saved.
     */
    private static boolean isUpdatable(@NotNull ObjectPropertyDescriptor property, @NotNull DBSEntityAttribute column) {
        if (!(column instanceof DBPSaveableObject saveable)) {
            return false;
        }
        saveable.setPersisted(true);
        try {
            return property.isEditable(column);
        } finally {
            saveable.setPersisted(false);
        }
    }

    /**
     * Sets the pending auto-generation of new columns as a change of saved ones, rendered after the keys. The statements
     * before it in the script create the table and the columns, so the driver writes a change of an existing column
     * (MySQL {@code ALTER TABLE … MODIFY COLUMN … AUTO_INCREMENT}); the model objects are marked saved only meanwhile.
     */
    private void setAutoGenerationLater(@NotNull DBSEntity table, @NotNull List<PendingGeneration> pending) throws DBException {
        if (pending.isEmpty()) {
            return;
        }
        Map<DBPSaveableObject, String> marked = new IdentityHashMap<>();
        try {
            markPersisted(table, marked);
            for (PendingGeneration generation : pending) {
                markPersisted(generation.column(), marked);
            }
            DBECommandContext context = newContext();
            for (PendingGeneration generation : pending) {
                PropertySourceEditable properties = new PropertySourceEditable(context, generation.column(), generation.column());
                if (!setProperty(properties, generation.column(), generation.propertyId(), generation.value())) {
                    autoGeneration.add(comment(NLS.bind(SchemaCompareMessages.script_auto_generated_not_set,
                        table.getName() + "." + generation.column().getName()))); //$NON-NLS-1$
                }
            }
            render(context, new HashMap<>(), autoGeneration);
        } finally {
            unmarkPersisted(marked);
        }
    }

    /**
     * The name to give a new object: like the text the user types for one, so a name whose quotes belong to it needs quotes
     * around it.
     */
    @NotNull
    private String getTypedName(@NotNull String name) {
        SQLDialect dialect = targetDataSource.getSQLDialect();
        return dialect.isQuotedIdentifier(name) ? dialect.getQuotedObjectName(name) : name;
    }

    /**
     * Lets a new object stand for the one the script has made by then, with its name on the server, until
     * {@link #unmarkPersisted}.
     *
     * @param marked gets the object with the name it had, null for one without a name
     */
    private void markPersisted(@NotNull Object object, @NotNull Map<DBPSaveableObject, String> marked) {
        if (object instanceof DBPSaveableObject saveable && !saveable.isPersisted()) {
            marked.put(saveable, object instanceof DBPNamedObject named ? named.getName() : null);
            saveable.setPersisted(true);
            SQLDialect dialect = targetDataSource.getSQLDialect();
            if (dialect.isObjectNamePlain() && object instanceof DBPNamedObject2 named) {
                named.setName(dialect.getUnquotedIdentifier(named.getName()));
            }
        }
    }

    private static void unmarkPersisted(@NotNull Map<DBPSaveableObject, String> marked) {
        marked.forEach((object, name) -> {
            object.setPersisted(false);
            if (object instanceof DBPNamedObject2 named) {
                named.setName(name);
            }
        });
    }

    /**
     * Changes an existing column's auto-generation, after the keys (see {@link #defineAutoGeneration}); a note where the
     * driver changes it on a new column only (SQL Server IDENTITY and its seed and increment, PostgreSQL and Oracle
     * identity) or has no such property. The note goes with the other notes of the column.
     */
    private void changeAutoGeneration(
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute targetColumn,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        DBECommandContext context = newContext();
        PropertySourceEditable properties = new PropertySourceEditable(context, targetColumn, targetColumn);
        ObjectPropertyDescriptor property = getAutoGenerationProperty(properties);
        Object value = property == null ? NOT_WRITABLE : getAutoGenerationValue(property, sourceColumn);
        if (value == NOT_WRITABLE || !property.isEditable(targetColumn)) {
            notes.add(noteNotGenerated(properties, sourceColumn, targetColumn,
                targetColumn.getParentObject().getName() + "." + targetColumn.getName())); //$NON-NLS-1$
            return;
        }
        if (Boolean.TRUE.equals(value) && lacksAutoIncrementKey(sourceColumn, targetColumn)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_auto_increment_no_key,
                targetColumn.getParentObject().getName() + "." + targetColumn.getName()))); //$NON-NLS-1$
            return;
        }
        properties.setPropertyValue(monitor, targetColumn, property, value);
        render(context, new HashMap<>(), autoGeneration);
    }

    /**
     * Whether MySQL would refuse AUTO_INCREMENT on the column (1075): no key starts with it. Asked for a source of another
     * database type, which may have an identity without a key, or a key that the script leaves out
     * ({@link #noteNotIndexable}). The script makes other indexes only after it.
     *
     * @param targetColumn the column of an existing table, whose own keys and indexes count too
     */
    private boolean lacksAutoIncrementKey(@NotNull DBSEntityAttribute sourceColumn, @Nullable DBSEntityAttribute targetColumn) throws DBException {
        if (result.isSameDialect() || !DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId())) {
            return false;
        }
        DBSEntity sourceTable = sourceColumn.getParentObject();
        DBSEntityConstraint primaryKey = SchemaComparer.getPrimaryKey(monitor, sourceTable);
        if (primaryKey != null && startsWith(SchemaComparer.getColumnNames(monitor, primaryKey), sourceColumn)
            && noteKeyNotIndexable(sourceTable, primaryKey, CLAUSE_PRIMARY_KEY, false) == null) {
            return false;
        }
        for (DBSEntityConstraint key : SchemaComparer.getUniqueKeys(monitor, sourceTable)) {
            if (startsWith(SchemaComparer.getColumnNames(monitor, key), sourceColumn) && noteKeyNotIndexable(sourceTable, key, CLAUSE_UNIQUE, false) == null) {
                return false;
            }
        }
        if (targetColumn != null) {
            DBSEntity targetTable = targetColumn.getParentObject();
            if (startsWith(SchemaComparer.getColumnNames(monitor, SchemaComparer.getPrimaryKey(monitor, targetTable)), targetColumn)) {
                return false;
            }
            if (targetTable instanceof DBSTable table) {
                for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                    if (startsWith(SchemaComparer.getColumnNames(monitor, index), targetColumn)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean startsWith(@NotNull List<String> columnNames, @NotNull DBSEntityAttribute column) {
        return !columnNames.isEmpty() && columnNames.get(0).equals(column.getName());
    }

    private void modifyColumn(@NotNull DBSEntityAttribute sourceColumn, @NotNull DBSEntityAttribute targetColumn, @NotNull SchemaCompareItem item) throws DBException {
        DBECommandContext context = newContext();
        PropertySourceEditable properties = new PropertySourceEditable(context, targetColumn, targetColumn);
        properties.collectProperties();
        List<DBEPersistAction> notes = new ArrayList<>();
        boolean autoGenerated = false;
        DBEPersistAction keptNote = keptColumns.get(targetColumn);
        if (keptNote != null) {
            notes.add(keptNote);
        }
        boolean generated = keptGeneratedColumns.contains(targetColumn);
        boolean jsonLeft = item.getDifferences().stream().anyMatch(difference -> difference.property() == SchemaCompareItem.Property.TYPE)
            && SchemaComparer.isMariaDBJson(monitor, targetColumn);
        for (SchemaCompareItem.Difference difference : item.getDifferences()) {
            if (keptNote != null && (isColumnAltered(difference) || generated && isPartOfGeneration(difference))) {
                continue;
            }
            switch (difference.property()) {
                case TYPE -> {
                    boolean text = targetColumn.getDataKind() == DBPDataKind.STRING;
                    // A user type is looked up on a new column of the target table, set as a new column's type is
                    String schemaType = getTargetSchemaType(sourceColumn);
                    DBSEntityAttribute lookup = schemaType == null ? null : createColumn(targetColumn.getParentObject());
                    if (isBetweenSQLServers()) {
                        setHiddenProperty(properties, targetColumn, SchemaComparer.PROP_XML_SCHEMA, getTargetXmlSchema(sourceColumn));
                    }
                    if (jsonLeft) {
                        // The server names a JSON column LONGTEXT: without a change of the text the driver writes no statement
                        setProperty(properties, targetColumn, PROP_FULL_TYPE_NAME, SchemaComparer.TYPE_JSON);
                    }
                    if (lookup != null && !setUserType(lookup, getTargetType(sourceColumn), schemaType)) {
                        notes.add(comment(NLS.bind(SchemaCompareMessages.script_type_not_found,
                            targetColumn.getParentObject().getName() + "." + targetColumn.getName(), schemaType))); //$NON-NLS-1$
                    } else if ((schemaType != null && lookup == null) || !setColumnType(properties, sourceColumn, targetColumn,
                        lookup == null ? null : ((DBSTypedObjectEx) lookup).getDataType())) {
                        notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_type, getNoteName(targetColumn))));
                    } else if (SchemaComparer.getCollationName(targetColumn) == null && (result.isSameDialect() || !text)) {
                        // A column that becomes text
                        setCollation(properties, sourceColumn, targetColumn, List.of(PROP_COLLATION, PROP_COLLATION_NAME), notes);
                    }
                }
                case COLLATION -> changeCollation(properties, sourceColumn, targetColumn, notes);
                case NULLABLE -> {
                    if (isRequired(sourceColumn)) {
                        dropDisabledNotNull(targetColumn);
                    }
                    if (!setProperty(properties, targetColumn, PROP_REQUIRED, isRequired(sourceColumn))) {
                        changeClause(targetColumn, CLAUSE_NOT_NULL, (isRequired(sourceColumn) ? "SET " : "DROP ") + CLAUSE_NOT_NULL, notes); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                    noteNullInKey(targetColumn.getParentObject(), sourceColumn, notes);
                }
                case DEFAULT -> {
                    String defaultValue = getTargetDefault(targetColumn.getParentObject(), sourceColumn, notes);
                    // An expression that can't be copied (a note says so) leaves the target's default alone
                    if (defaultValue != null || SchemaComparer.normalizeDefault(sourceColumn.getDefaultValue()).isEmpty()) {
                        String defaultOnNull = resolveDefaultOnNull(targetColumn.getParentObject(), sourceColumn, targetColumn, notes);
                        if (result.isSameDialect()) {
                            setHiddenProperty(properties, targetColumn, SchemaComparer.PROP_DEFAULT_ON_NULL, defaultOnNull);
                            if (SchemaComparer.normalizeDefault(defaultValue).equals(SchemaComparer.normalizeDefault(targetColumn.getDefaultValue()))) {
                                // Only ON NULL differs: if the target can't take it, there is nothing to change
                                defaultValue = targetColumn.getDefaultValue();
                            }
                        }
                        if (!setProperty(properties, targetColumn, PROP_DEFAULT_VALUE, defaultValue)) {
                            changeClause(targetColumn, CLAUSE_DEFAULT,
                                CommonUtils.isEmptyTrimmed(defaultValue) ? "DROP DEFAULT" : "SET DEFAULT " + defaultValue, notes); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                    }
                }
                case ON_UPDATE -> setOnUpdate(properties, targetColumn, difference.sourceValue());
                case VISIBILITY -> setInvisible(properties, targetColumn, CLAUSE_INVISIBLE.equals(difference.sourceValue()));
                case AUTO_GENERATED -> autoGenerated = true;
                case ATTRIBUTES -> changeAttributes(item, properties, sourceColumn, targetColumn, notes);
                case DESCRIPTION -> {
                    // In the same command: MySQL writes the comment in the column's MODIFY COLUMN
                    if (!setDescription(properties, targetColumn, difference.sourceValue())) {
                        notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_description, getFullName(targetColumn))));
                    }
                }
                default -> {
                }
            }
        }
        int rendered = columns.size();
        render(context, new HashMap<>(), columns);
        if (jsonLeft) {
            dropJsonCheck(targetColumn, columns.subList(rendered, columns.size()));
        }
        if (autoGenerated) {
            // A statement of its own after the keys (a type change above is in the model already)
            changeAutoGeneration(sourceColumn, targetColumn, notes);
        }
        columns.addAll(notes);
    }

    /**
     * Changes NOT NULL or the default of a column whose driver has no such change: most drivers without an own column manager,
     * which would leave it out without a word. H2 gets a statement, except for an identity or a generated column: H2 refuses to
     * take NOT NULL from the one and ignores a default for both. Anything else gets a comment.
     */
    private void changeClause(
        @NotNull DBSEntityAttribute targetColumn,
        @NotNull String clause,
        @NotNull String change,
        @NotNull List<DBEPersistAction> notes
    ) {
        if (DIALECT_H2.equals(targetDataSource.getSQLDialect().getDialectId()) && !targetColumn.isAutoGenerated()) {
            columns.add(new SQLDatabasePersistAction("Change column", //$NON-NLS-1$
                "ALTER TABLE " + getFullName(targetColumn.getParentObject()) + " ALTER COLUMN " //$NON-NLS-1$ //$NON-NLS-2$
                    + DBUtils.getQuotedIdentifier(targetColumn) + " " + change)); //$NON-NLS-1$
        } else {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_column,
                targetColumn.getParentObject().getName() + "." + targetColumn.getName(), clause))); //$NON-NLS-1$
        }
    }

    /**
     * The XML schema collection of a SQL Server column as the target names it, or null.
     */
    @Nullable
    private String getTargetXmlSchema(@NotNull DBSEntityAttribute sourceColumn) throws DBException {
        return isBetweenSQLServers() && SchemaComparer.readHiddenProperty(monitor, sourceColumn, SchemaComparer.PROP_XML_SCHEMA) instanceof String schema
            ? names.remap(schema) : null;
    }

    private boolean isXmlSchemaMissing(@NotNull DBSEntity table, @NotNull String xmlSchema) throws DBException {
        // The driver looks for it for a new column
        DBSEntityAttribute lookup = createColumn(table);
        if (lookup == null) {
            return false;
        }
        setHiddenProperty(new PropertySourceEditable(newContext(), lookup, lookup), lookup, SchemaComparer.PROP_XML_SCHEMA, xmlSchema);
        return SchemaComparer.readHiddenProperty(monitor, lookup, SchemaComparer.PROP_MISSING_XML_SCHEMA) != null;
    }

    /**
     * Changes what a SQL Server column is besides its type. Each attribute has its own statement, which has other obstacles than
     * a change of the type; one that the server refuses gets a comment. A mask that only the target has stays: the script shows no
     * value that is hidden now.
     */
    private void changeAttributes(
        @NotNull SchemaCompareItem item,
        @NotNull PropertySourceEditable properties,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute targetColumn,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        String name = targetColumn.getParentObject().getName() + "." + targetColumn.getName(); //$NON-NLS-1$
        for (String property : List.of(SchemaComparer.PROP_PERIOD_CLAUSE, SchemaComparer.PROP_ENCRYPTION)) {
            Object sourceClause = SchemaComparer.readHiddenProperty(monitor, sourceColumn, property);
            Object targetClause = SchemaComparer.readHiddenProperty(monitor, targetColumn, property);
            if (!Objects.equals(sourceClause, targetClause)) {
                notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_column, name, sourceClause != null ? sourceClause : targetClause)));
            }
        }
        if (isSet(sourceColumn, SchemaComparer.PROP_FILESTREAM) != isSet(targetColumn, SchemaComparer.PROP_FILESTREAM)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_column, name, SchemaComparer.CLAUSE_FILESTREAM)));
        }
        if (isSet(sourceColumn, SchemaComparer.PROP_COLUMN_SET) != isSet(targetColumn, SchemaComparer.PROP_COLUMN_SET)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_column, name, SchemaComparer.CLAUSE_COLUMN_SET)));
            return;
        }
        Object sourceMask = SchemaComparer.readHiddenProperty(monitor, sourceColumn, SchemaComparer.PROP_MASKING_FUNCTION);
        Object targetMask = SchemaComparer.readHiddenProperty(monitor, targetColumn, SchemaComparer.PROP_MASKING_FUNCTION);
        // One that stays has its old type, else it has the source's
        String keptType = SchemaComparer.getXmlType(targetColumn.getFullTypeName(),
            SchemaComparer.readHiddenProperty(monitor, targetColumn, SchemaComparer.PROP_XML_SCHEMA));
        SQLServerColumnChange kept = !keptColumns.containsKey(targetColumn) ? null : new SQLServerColumnChange(
            keptType, keptType, SchemaComparer.getSchemaTypeName(targetColumn) != null, false, false);
        if (sourceMask == null && targetMask != null) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_mask_kept, name, targetMask)));
        } else if (sourceMask != null && !sourceMask.equals(targetMask)) {
            List<String> refused = getAttributeObstacles(item, targetColumn, SQLServerColumnChange::isMaskRefusedBy, false);
            if (kept != null && kept.isMaskRefused(sourceMask.toString())) {
                refused.add(keptType);
            }
            if (isSet(targetColumn, SchemaComparer.PROP_SPARSE) && hasColumnSet(targetColumn.getParentObject())) {
                refused.add(SchemaComparer.CLAUSE_COLUMN_SET);
            }
            changeAttribute(properties, targetColumn, SchemaComparer.PROP_MASKING_FUNCTION, sourceMask,
                SchemaComparer.getMaskClause(sourceMask.toString()), refused, notes);
        }
        boolean sparse = isSet(sourceColumn, SchemaComparer.PROP_SPARSE);
        if (sparse != isSet(targetColumn, SchemaComparer.PROP_SPARSE)) {
            List<String> refused = getAttributeObstacles(item, targetColumn, obstacle -> SQLServerColumnChange.isSparseRefusedBy(obstacle, sparse), true);
            if (sparse && targetColumn.isRequired()) {
                refused.add(CLAUSE_NOT_NULL);
            }
            if (sparse && !CommonUtils.isEmpty(targetColumn.getDefaultValue())) {
                refused.add(CLAUSE_DEFAULT);
            }
            if (sparse && kept != null && kept.isSparseRefused()) {
                refused.add(keptType);
            }
            // The script adds the source's column set first
            if (sparse && (sourceMask != null || targetMask != null)
                && (hasColumnSet(targetColumn.getParentObject()) || hasColumnSet(sourceColumn.getParentObject()))) {
                refused.add(SchemaComparer.CLAUSE_COLUMN_SET);
            }
            changeAttribute(properties, targetColumn, SchemaComparer.PROP_SPARSE, sparse,
                (sparse ? "ADD " : "DROP ") + SchemaComparer.CLAUSE_SPARSE, refused, notes); //$NON-NLS-1$ //$NON-NLS-2$
        }
        boolean rowGuidCol = isSet(sourceColumn, SchemaComparer.PROP_ROW_GUID_COL);
        if (rowGuidCol != isSet(targetColumn, SchemaComparer.PROP_ROW_GUID_COL)) {
            List<String> refused = new ArrayList<>();
            String other = rowGuidCol ? getOtherRowGuidCol(targetColumn.getParentObject(), targetColumn) : null;
            if (other != null) {
                refused.add(other);
            }
            if (rowGuidCol && kept != null && !targetColumn.getFullTypeName().equalsIgnoreCase(sourceColumn.getFullTypeName())) {
                refused.add(keptType);
            }
            if (rowGuidCol && isSet(targetColumn, SchemaComparer.PROP_SPARSE)) {
                refused.add(SchemaComparer.CLAUSE_SPARSE);
            }
            changeAttribute(properties, targetColumn, SchemaComparer.PROP_ROW_GUID_COL, rowGuidCol,
                (rowGuidCol ? "ADD " : "DROP ") + SchemaComparer.CLAUSE_ROW_GUID_COL, refused, notes); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    private void changeAttribute(
        @NotNull PropertySourceEditable properties,
        @NotNull DBSEntityAttribute column,
        @NotNull String property,
        @NotNull Object value,
        @NotNull String clause,
        @NotNull List<String> refused,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        if (refused.isEmpty()) {
            setHiddenProperty(properties, column, property, value);
        } else {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_column_change_refused,
                new Object[] {column.getParentObject().getName() + "." + column.getName(), clause, String.join(", ", refused)}))); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * What keeps the server from changing an attribute of the column and is still there when the columns change.
     *
     * @param refuses  whether a kind of {@link SchemaComparer#getAlterObstacles} does
     * @param anyIndex whether each index of the column does, else one with the column in its condition
     */
    @NotNull
    private List<String> getAttributeObstacles(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntityAttribute column,
        @NotNull Predicate<String> refuses,
        boolean anyIndex
    ) throws DBException {
        List<String> refused = new ArrayList<>();
        SchemaCompareItem tableItem = Objects.requireNonNull(item.getParent());
        for (Map.Entry<String, List<String>> obstacle : SchemaComparer.getAlterObstacles(monitor, column).entrySet()) {
            if (!refuses.test(obstacle.getKey())) {
                continue;
            }
            if (obstacle.getValue().isEmpty()) {
                refused.add(obstacle.getKey());
            }
            for (String name : obstacle.getValue()) {
                if (!isDroppedBefore(tableItem, obstacle.getKey(), name)) {
                    refused.add(obstacle.getKey() + " " + name); //$NON-NLS-1$
                }
            }
        }
        if (column.getParentObject() instanceof DBSTable table) {
            Set<DBSObject> dropped = getDroppedIndexes(tableItem);
            dropped.addAll(remadeIndexes.getOrDefault(table, Map.of()).keySet());
            for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                SQLServerColumnChange.Use use = dropped.contains(index) ? null : getUse(index, column);
                if (use == SQLServerColumnChange.Use.CONDITION || use != null && anyIndex) {
                    refused.add(CLAUSE_INDEX + " " + index.getName()); //$NON-NLS-1$
                }
            }
        }
        return refused;
    }

    /**
     * The column manager repeats the CHECK of a MariaDB column in the statement that changes it. The one that makes the column
     * JSON goes with the type.
     */
    private static void dropJsonCheck(@NotNull DBSEntityAttribute column, @NotNull List<DBEPersistAction> actions) {
        String check = " CHECK (json_valid(`" + column.getName().replace("`", "``") + "`))"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        actions.replaceAll(action -> action.getScript() != null && action.getScript().endsWith(check)
            ? new SQLDatabasePersistAction(action.getTitle(), action.getScript().substring(0, action.getScript().length() - check.length()))
            : action);
    }

    /**
     * Leaves a column as it is whose expression differs, or which is generated on one side only. Some servers can change it (or a
     * part of it), but a script that computes the stored values again must not do so without a word, and dropping the column to add
     * it again loses its values. So does a computed column of SQL Server with the same expression and another type: the server
     * takes no ALTER COLUMN for it (4928), its type is that of the expression. Before {@link #planColumnChanges}: no index is
     * dropped for a column that stays.
     */
    private void keepGeneratedColumns() throws DBException {
        if (!result.isSameDialect()) {
            return;
        }
        for (SchemaCompareItem item : result.getItems()) {
            if (!item.isSelected() || item.getKind() != SchemaCompareItem.Kind.TABLE || item.getStatus() != SchemaCompareItem.Status.DIFFERENT) {
                continue;
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (!child.isSelected() || child.getKind() != SchemaCompareItem.Kind.COLUMN
                    || child.getStatus() != SchemaCompareItem.Status.DIFFERENT || !(child.getTarget() instanceof DBSEntityAttribute targetColumn)) {
                    continue;
                }
                List<SchemaCompareItem.Difference> differences = child.getDifferences();
                String name = targetColumn.getParentObject().getName() + "." + targetColumn.getName(); //$NON-NLS-1$
                String note = null;
                SchemaCompareItem.Difference expression = differences.stream()
                    .filter(d -> d.property() == SchemaCompareItem.Property.EXPRESSION).findFirst().orElse(null);
                if (expression != null) {
                    note = NLS.bind(SchemaCompareMessages.script_generated_column_kept, new Object[] {name,
                        CommonUtils.notNull(expression.sourceValue(), SchemaCompareMessages.script_ordinary_column),
                        CommonUtils.notNull(expression.targetValue(), SchemaCompareMessages.script_ordinary_column)});
                } else if (isBetweenSQLServers() && SchemaComparer.getComputedExpression(monitor, targetColumn) != null
                    && differences.stream().anyMatch(d -> isColumnAltered(d) || isPartOfGeneration(d))) {
                    note = NLS.bind(SchemaCompareMessages.script_computed_column_follows, name);
                }
                if (note != null) {
                    keptColumns.put(targetColumn, comment(note));
                    keptGeneratedColumns.add(targetColumn);
                }
            }
        }
        // The keys and indexes the script makes meet the type the column keeps
        getColumnsOfChangedType().removeAll(keptColumns.keySet());
    }

    /**
     * Leaves a SQL Server column as it is that would get another type while its default is hidden from the login: most such changes
     * need the default dropped and made again.
     */
    private void keepHiddenDefaults() throws DBException {
        for (SchemaCompareItem item : result.getItems()) {
            for (SchemaCompareItem child : item.getChildren()) {
                if (isScripted(item) && isScripted(child) && child.getKind() == SchemaCompareItem.Kind.COLUMN
                    && child.getStatus() == SchemaCompareItem.Status.DIFFERENT && child.getTarget() instanceof DBSEntityAttribute targetColumn
                    && child.getDifferences().stream().anyMatch(difference -> difference.property() == SchemaCompareItem.Property.TYPE)
                    && CLAUSE_DEFAULT.equals(SchemaComparer.getHiddenDefinition(monitor, targetColumn))) {
                    keptColumns.put(targetColumn, comment(NLS.bind(SchemaCompareMessages.script_default_hidden,
                        targetColumn.getParentObject().getName() + "." + targetColumn.getName()))); //$NON-NLS-1$
                }
            }
        }
        getColumnsOfChangedType().removeAll(keptColumns.keySet());
    }

    /**
     * Between database types, leaves a column as it is that becomes text and whose stored values the server would change without
     * an error: the values would be neither the old ones nor the source's. Where the server keeps the values or refuses the
     * change, the script has the statement. Before {@link #planColumnChanges}: no index is dropped for a column that stays.
     */
    private void keepStoredValues() throws DBException {
        if (result.isSameDialect()) {
            return;
        }
        for (SchemaCompareItem item : result.getItems()) {
            if (!item.isSelected() || item.getKind() != SchemaCompareItem.Kind.TABLE) {
                continue;
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (!child.isSelected() || child.getKind() != SchemaCompareItem.Kind.COLUMN
                    || child.getStatus() != SchemaCompareItem.Status.DIFFERENT
                    || child.getDifferences().stream().noneMatch(d -> d.property() == SchemaCompareItem.Property.TYPE)) {
                    continue;
                }
                DBSEntityAttribute sourceColumn = (DBSEntityAttribute) requireSource(child);
                DBSEntityAttribute targetColumn = (DBSEntityAttribute) requireTarget(child);
                String typeAfter = getTargetType(sourceColumn);
                String message = getValueChange(DBStructUtils.resolveDomain(sourceColumn, targetDataSource), targetColumn, typeAfter);
                if (message != null) {
                    keptColumns.put(targetColumn, comment(NLS.bind(message, new Object[] {
                        targetColumn.getParentObject().getName() + "." + targetColumn.getName(), targetColumn.getFullTypeName(), typeAfter}))); //$NON-NLS-1$
                }
            }
        }
        // The keys and indexes the script makes meet the type the column keeps
        getColumnsOfChangedType().removeAll(keptColumns.keySet());
    }

    /**
     * The message about what the server does to the stored values of a column that becomes text, or null when they stay as they
     * are or the server refuses the change.
     */
    @Nullable
    private String getValueChange(@NotNull DBSEntityAttribute sourceColumn, @NotNull DBSEntityAttribute targetColumn, @NotNull String typeAfter)
        throws DBException {
        String dialect = targetDataSource.getSQLDialect().getDialectId();
        if (!TYPES_SHORTENED_AS_TEXT.containsKey(dialect) || !TEXT_TYPES.contains(getPlainTypeName(typeAfter))) {
            return null;
        }
        String typeBefore = getPlainTypeName(targetColumn.getTypeName());
        if (TYPES_OF_OTHER_BYTES.get(dialect).contains(typeBefore)
            || DIALECT_MYSQL.equals(dialect) && MYSQL_BYTE_TYPES.contains(typeBefore) && !isTextInUtf8(targetColumn.getParentObject())) {
            return SchemaCompareMessages.script_column_values_bytes;
        }
        if (targetColumn.getDataKind() == DBPDataKind.NUMERIC && sourceColumn.getMaxLength() != 1
            && BIT_STRING_TYPES.contains(getPlainTypeName(sourceColumn.getTypeName()))
            && DBStructUtils.getForeignTextLength(sourceColumn, null) != null) {
            return SchemaCompareMessages.script_column_values_bits;
        }
        return TYPES_SHORTENED_AS_TEXT.get(dialect).contains(typeBefore) ? SchemaCompareMessages.script_column_values_shortened : null;
    }

    @NotNull
    private static String getPlainTypeName(@NotNull String type) {
        String name = SQLUtils.stripColumnTypeModifiers(type).toLowerCase(Locale.ROOT);
        return name.substring(name.lastIndexOf('.') + 1);
    }

    /**
     * Whether MySQL gives a column that becomes text, which takes the default character set of its table, the one that the app
     * writes text as bytes in. The bytes then read as the same text, and others are refused (1366).
     */
    private boolean isTextInUtf8(@NotNull DBSEntity table) throws DBException {
        return SchemaComparer.readProperty(monitor, table, List.of(PROP_CHARSET)) instanceof DBPNamedObject charset
            && UTF8_CHARSETS.contains(charset.getName());
    }

    /**
     * Sets or removes (null) the ON UPDATE clause of a MySQL or MariaDB column. Its other attributes in the same text stay.
     */
    private void setOnUpdate(@NotNull PropertySourceEditable properties, @NotNull DBSEntityAttribute column, @Nullable String onUpdate)
        throws DBException {
        Object extra = SchemaComparer.readProperty(monitor, column, List.of(SchemaComparer.PROP_EXTRA_INFO));
        String others = SchemaComparer.ON_UPDATE.matcher(extra == null ? "" : extra.toString()).replaceFirst("") //$NON-NLS-1$ //$NON-NLS-2$
            // MariaDB: "on update current_timestamp(), INVISIBLE"
            .replaceFirst("^\\s*,", "").strip(); //$NON-NLS-1$ //$NON-NLS-2$
        setProperty(properties, column, SchemaComparer.PROP_EXTRA_INFO,
            onUpdate == null ? others : (CLAUSE_ON_UPDATE.strip() + " " + onUpdate + " " + others).strip()); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Hides a MySQL or MariaDB column from {@code SELECT *}, or shows it. Its other attributes in the same text stay.
     */
    private void setInvisible(@NotNull PropertySourceEditable properties, @NotNull DBSEntityAttribute column, boolean invisible)
        throws DBException {
        Object extra = SchemaComparer.readProperty(monitor, column, List.of(SchemaComparer.PROP_EXTRA_INFO));
        String others = SchemaComparer.INVISIBLE.matcher(extra == null ? "" : extra.toString()).replaceFirst("").strip(); //$NON-NLS-1$ //$NON-NLS-2$
        setProperty(properties, column, SchemaComparer.PROP_EXTRA_INFO, invisible ? (others + " " + CLAUSE_INVISIBLE).strip() : others); //$NON-NLS-1$
    }

    /**
     * Whether this belongs to a column that stays as it is ({@link #keptColumns}). A collation gets a comment ({@link #changeCollation}).
     */
    private static boolean isColumnAltered(@NotNull SchemaCompareItem.Difference difference) {
        return difference.property() == SchemaCompareItem.Property.TYPE || difference.property() == SchemaCompareItem.Property.NULLABLE;
    }

    /**
     * Whether a column that is generated on one side only, or in another way, can't take this without the rest of its definition.
     */
    private static boolean isPartOfGeneration(@NotNull SchemaCompareItem.Difference difference) {
        return switch (difference.property()) {
            case EXPRESSION, DEFAULT, COLLATION, ON_UPDATE, AUTO_GENERATED, ATTRIBUTES -> true;
            default -> false;
        };
    }

    /**
     * A change of a SQL Server column's type or nullability, and the indexes to make again after it with their definitions.
     */
    private record ColumnChange(
        @NotNull DBSTable table,
        @NotNull DBSEntityAttribute column,
        @NotNull SQLServerColumnChange change,
        @NotNull String typeAfter,
        @NotNull Map<DBSTableIndex, String> remade
    ) {
    }

    /**
     * SQL Server refuses {@code ALTER COLUMN} while an index uses the column (5074, {@link SQLServerColumnChange#isRefused}).
     * Finds the indexes the script drops before the changes of their table's columns and makes again right after them. A lost
     * index is worse than a column that is not changed: where one can't be made again as it was, or its new form might be
     * refused, the column stays and a comment names what is in the way. So does a column that the server refuses to change
     * for another reason ({@link #getAlterObstacles}): the script would stop with the indexes dropped. Before all
     * statements, as their making changes the model.
     * <p>
     * Oracle, MySQL and MariaDB change a column with its indexes, or never ({@link RefusedTypeChange}): then the column stays.
     */
    private void planColumnChanges() throws DBException {
        String dialect = targetDataSource.getSQLDialect().getDialectId();
        boolean sqlServer = DIALECT_SQLSERVER.equals(dialect);
        if (!sqlServer && !DIALECT_ORACLE.equals(dialect) && !DIALECT_MYSQL.equals(dialect)) {
            return;
        }
        List<ColumnChange> changes = new ArrayList<>();
        for (SchemaCompareItem item : result.getItems()) {
            if (!item.isSelected() || item.getKind() != SchemaCompareItem.Kind.TABLE
                || item.getStatus() != SchemaCompareItem.Status.DIFFERENT || !(item.getTarget() instanceof DBSTable table)) {
                continue;
            }
            Set<DBSObject> dropped = null;
            for (SchemaCompareItem child : item.getChildren()) {
                if (!child.isSelected() || child.getKind() != SchemaCompareItem.Kind.COLUMN || child.getStatus() != SchemaCompareItem.Status.DIFFERENT
                    || child.getDifferences().stream().noneMatch(SchemaScriptGenerator::isColumnAltered)
                    || keptColumns.containsKey(child.getTarget())) {
                    continue;
                }
                dropped = dropped != null ? dropped : getDroppedIndexes(item);
                if (!sqlServer) {
                    keepRefusedType(table, child, dropped);
                    continue;
                }
                ColumnChange change = planColumnChange(table, item, child, dropped);
                if (change != null) {
                    changes.add(change);
                }
            }
        }
        keepReferencedTypes(changes);
        for (ColumnChange change : changes) {
            if (!change.remade.isEmpty()) {
                remadeIndexes.computeIfAbsent(change.table, t -> new LinkedHashMap<>()).putAll(change.remade);
            }
        }
        // The keys and indexes the script makes meet the type the column keeps
        getColumnsOfChangedType().removeAll(keptColumns.keySet());
    }

    /**
     * Leaves a column of Oracle, MySQL or MariaDB as it is when the server always refuses its new type.
     */
    private void keepRefusedType(@NotNull DBSTable table, @NotNull SchemaCompareItem item, @NotNull Set<DBSObject> dropped) throws DBException {
        if (item.getDifferences().stream().noneMatch(d -> d.property() == SchemaCompareItem.Property.TYPE)) {
            return;
        }
        DBSEntityAttribute sourceColumn = (DBSEntityAttribute) requireSource(item);
        DBSEntityAttribute targetColumn = (DBSEntityAttribute) requireTarget(item);
        String type = getTargetType(sourceColumn);
        String typeBefore = getPlainTypeName(targetColumn.getTypeName());
        String typeAfter = getPlainTypeName(type);
        List<String> refused = new ArrayList<>();
        if (DIALECT_ORACLE.equals(targetDataSource.getSQLDialect().getDialectId())) {
            if (RefusedTypeChange.isRefusedByOracle(typeBefore, typeAfter)) {
                refused.add(targetColumn.getFullTypeName() + " -> " + type); //$NON-NLS-1$
            }
        } else {
            for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                RefusedTypeChange.Use use = dropped.contains(index) ? null : getMySQLUse(index, targetColumn, typeBefore);
                if (use != null && RefusedTypeChange.isRefusedByMySQL(use, typeAfter, isMariaDB(targetDataSource))) {
                    refused.add((index.isPrimary() ? CLAUSE_PRIMARY_KEY : CLAUSE_INDEX + " " + index.getName())); //$NON-NLS-1$
                }
            }
        }
        if (!refused.isEmpty()) {
            keepColumn(table, targetColumn, type + " " + (isRequired(sourceColumn) ? CLAUSE_NOT_NULL : "NULL"), //$NON-NLS-1$ //$NON-NLS-2$
                SchemaCompareMessages.script_column_change_refused, refused);
        }
    }

    /**
     * What a MySQL or MariaDB index has the column for, null when it doesn't use it. An expression that reads the column is not one:
     * the server takes the new type.
     */
    @Nullable
    private RefusedTypeChange.Use getMySQLUse(@NotNull DBSTableIndex index, @NotNull DBSEntityAttribute column, @NotNull String type)
        throws DBException {
        List<? extends DBSTableIndexColumn> indexColumns = CommonUtils.safeList(index.getAttributeReferences(monitor));
        for (DBSTableIndexColumn indexColumn : indexColumns) {
            if (indexColumn.getAttribute() != column) {
                continue;
            }
            if (INDEX_FULLTEXT.equals(index.getIndexType().getId())) {
                return RefusedTypeChange.Use.FULLTEXT;
            }
            if (RefusedTypeChange.isSpatial(type)) {
                // Its only kind of index
                return RefusedTypeChange.Use.SPATIAL;
            }
            if (SchemaComparer.readProperty(monitor, indexColumn, List.of(PROP_SUB_PART)) != null) {
                return RefusedTypeChange.Use.PREFIX;
            }
            return index.isPrimary() ? RefusedTypeChange.Use.PRIMARY : index.isUnique() ? RefusedTypeChange.Use.UNIQUE
                : indexColumns.size() == 1 ? RefusedTypeChange.Use.SINGLE : RefusedTypeChange.Use.COMPOSITE;
        }
        return null;
    }

    /**
     * The change of a column, or null when the column stays ({@link #keptColumns}).
     */
    @Nullable
    private ColumnChange planColumnChange(
        @NotNull DBSTable table,
        @NotNull SchemaCompareItem tableItem,
        @NotNull SchemaCompareItem item,
        @NotNull Set<DBSObject> dropped
    ) throws DBException {
        DBSEntityAttribute sourceColumn = (DBSEntityAttribute) requireSource(item);
        DBSEntityAttribute targetColumn = (DBSEntityAttribute) requireTarget(item);
        boolean typeChanged = item.getDifferences().stream().anyMatch(d -> d.property() == SchemaCompareItem.Property.TYPE);
        boolean required = isRequired(sourceColumn);
        String type = typeChanged ? getTargetType(sourceColumn) : targetColumn.getFullTypeName();
        if (typeChanged) {
            String xmlSchema = getTargetXmlSchema(sourceColumn);
            type = SchemaComparer.getXmlType(type, xmlSchema);
            if (xmlSchema != null && isXmlSchemaMissing(table, xmlSchema)) {
                keptColumns.put(targetColumn, comment(NLS.bind(SchemaCompareMessages.script_type_not_found,
                    table.getName() + "." + targetColumn.getName(), type))); //$NON-NLS-1$
                return null;
            }
        }
        String typeBefore = SchemaComparer.getXmlType(targetColumn.getFullTypeName(),
            typeChanged ? SchemaComparer.readHiddenProperty(monitor, targetColumn, SchemaComparer.PROP_XML_SCHEMA) : null);
        SQLServerColumnChange change = new SQLServerColumnChange(typeBefore, type,
            typeChanged && getTargetSchemaType(sourceColumn) != null, required && !targetColumn.isRequired(), !required && targetColumn.isRequired());
        Map<DBSTableIndex, String> remade = new LinkedHashMap<>();
        // The statement has the source's mask in place of the old one
        boolean maskReplaced = item.getDifferences().stream().anyMatch(d -> d.property() == SchemaCompareItem.Property.ATTRIBUTES)
            && SchemaComparer.readHiddenProperty(monitor, sourceColumn, SchemaComparer.PROP_MASKING_FUNCTION) != null;
        List<String> refused = getAlterObstacles(tableItem, targetColumn, change, maskReplaced);
        List<String> fixed = new ArrayList<>();
        List<String> unfit = new ArrayList<>();
        for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
            SQLServerColumnChange.Use use = dropped.contains(index) ? null : getUse(index, targetColumn);
            // A clustered columnstore index holds all columns and lets them change
            if (use != null && SchemaComparer.isClustered(index)
                && Boolean.TRUE.equals(SchemaComparer.readProperty(monitor, index, List.of(PROP_COLUMN_STORE)))) {
                if (change.isRefusedByColumnStore()) {
                    refused.add("COLUMNSTORE INDEX " + index.getName()); //$NON-NLS-1$
                }
                continue;
            }
            if (use == null || !change.isRefused(use)) {
                continue;
            }
            String definition = null;
            List<String> obstacles;
            try {
                obstacles = SchemaComparer.getRemakeObstacles(monitor, index);
                definition = SchemaComparer.readDefinition(monitor, index);
            } catch (DBException e) {
                obstacles = List.of(getErrorText(e));
            }
            if (!obstacles.isEmpty() || definition == null) {
                fixed.add(index.getName() + (obstacles.isEmpty() ? "" : " (" + String.join(", ", obstacles) + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            } else if (!change.canBeRemade(use, index.isUnique()) || use == SQLServerColumnChange.Use.KEY && !fitsIndexKey(table, index, targetColumn, change)) {
                unfit.add(index.getName());
            } else {
                remade.put(index, definition.strip());
            }
        }
        String typeAfter = type + " " + (required ? CLAUSE_NOT_NULL : "NULL"); //$NON-NLS-1$ //$NON-NLS-2$
        if (!refused.isEmpty()) {
            refused.addAll(fixed);
            keepColumn(table, targetColumn, typeAfter, SchemaCompareMessages.script_column_change_refused, refused);
        } else if (!fixed.isEmpty()) {
            keepColumn(table, targetColumn, typeAfter, SchemaCompareMessages.script_column_index_kept, fixed);
        } else if (!unfit.isEmpty()) {
            keepColumn(table, targetColumn, typeAfter, SchemaCompareMessages.script_column_index_unfit, unfit);
        } else {
            return new ColumnChange(table, targetColumn, change, typeAfter, remade);
        }
        return null;
    }

    private void keepColumn(
        @NotNull DBSTable table,
        @NotNull DBSEntityAttribute column,
        @NotNull String typeAfter,
        @NotNull String message,
        @NotNull List<String> reasons
    ) {
        keptColumns.put(column, comment(NLS.bind(message,
            new Object[] {table.getName() + "." + column.getName(), typeAfter, String.join(", ", reasons)}))); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static String getErrorText(@NotNull DBException e) {
        return String.valueOf(e.getMessage()).replaceAll("\\s+", " "); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Why the server refuses the change of a column, indexes aside: the types, or what uses the column and is still there when
     * the columns change. The reason why the catalog can't be read is one too: nobody knows then what is in the way.
     */
    @NotNull
    private List<String> getAlterObstacles(
        @NotNull SchemaCompareItem tableItem,
        @NotNull DBSEntityAttribute column,
        @NotNull SQLServerColumnChange change,
        boolean maskReplaced
    ) throws DBException {
        List<String> reasons = new ArrayList<>();
        if (change.isConversionRefused()) {
            reasons.add(change.typeBefore() + " -> " + change.typeAfter()); //$NON-NLS-1$
        }
        Map<String, List<String>> obstacles;
        try {
            obstacles = SchemaComparer.getAlterObstacles(monitor, column);
        } catch (DBException e) {
            reasons.add(getErrorText(e));
            return reasons;
        }
        for (Map.Entry<String, List<String>> obstacle : obstacles.entrySet()) {
            if (maskReplaced && OBSTACLE_MASKED.equals(obstacle.getKey())) {
                continue;
            }
            if (obstacle.getValue().isEmpty() && change.isRefusedBy(obstacle.getKey(), null)) {
                reasons.add(obstacle.getKey());
            }
            for (String name : obstacle.getValue()) {
                if (change.isRefusedBy(obstacle.getKey(), name) && !isDroppedBefore(tableItem, obstacle.getKey(), name)) {
                    reasons.add(obstacle.getKey() + " " + name); //$NON-NLS-1$
                }
            }
        }
        return reasons;
    }

    /**
     * Whether the script drops something that uses a column of the table before the columns change.
     */
    private boolean isDroppedBefore(@NotNull SchemaCompareItem tableItem, @NotNull String obstacle, @NotNull String name) throws DBException {
        switch (obstacle) {
            case OBSTACLE_FOREIGN_KEY -> {
                DBSEntity table = (DBSEntity) requireTarget(tableItem);
                List<DBSEntityAssociation> keys = new ArrayList<>(SchemaComparer.getForeignKeys(monitor, table));
                keys.addAll(getReferencingKeys(table));
                for (DBSEntityAssociation key : keys) {
                    DBSEntity owner = key.getParentObject();
                    if (owner != null && owner.getParentObject() != null
                        && name.equalsIgnoreCase(owner.getParentObject().getName() + "." + owner.getName() + "." + key.getName())) { //$NON-NLS-1$ //$NON-NLS-2$
                        // The script drops and makes it again (addDependentForeignKeys), unless its item changes its description alone
                        SchemaCompareItem item = findForeignKeyItem(key);
                        return item == null || !item.isSelected() || item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET
                            || !item.getDifferences().stream().allMatch(SchemaScriptGenerator::isDescription);
                    }
                }
                return false;
            }
            case OBSTACLE_COMPUTED_COLUMN -> {
                return tableItem.getChildren().stream().anyMatch(child -> isScripted(child) && child.getKind() == SchemaCompareItem.Kind.COLUMN
                    && child.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET && requireTarget(child).getName().equalsIgnoreCase(name));
            }
            case OBSTACLE_VIEW, OBSTACLE_FUNCTION -> {
                for (SchemaCompareItem item : result.getItems()) {
                    if (isScripted(item) && item.getTarget() != null
                        && (item.getKind() == SchemaCompareItem.Kind.VIEW || item.getKind() == SchemaCompareItem.Kind.ROUTINE)
                        && name.equalsIgnoreCase(result.getTarget().getName() + "." + item.getTarget().getName())) { //$NON-NLS-1$
                        return isDroppedBefore(item);
                    }
                }
                return false;
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * Whether the item's view or routine, which uses a table that changes, is dropped ({@link #replaceDefinition}). Not when its own
     * difference isn't selected, or is one that {@link #change} sets in place.
     */
    private boolean isDroppedBefore(@NotNull SchemaCompareItem item) throws DBException {
        if (item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
            return true;
        }
        if (!item.isOwnSelected() || item.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith)) {
            return false;
        }
        DBSObject source = requireSource(item);
        String definition = readScriptDefinition(source);
        return definition != null && getMissingType(source) == null
            && (item.getKind() == SchemaCompareItem.Kind.VIEW || !REPLACING_CREATE.matcher(names.remap(definition)).find());
    }

    @Nullable
    private SchemaCompareItem findForeignKeyItem(@NotNull DBSEntityAssociation key) {
        for (SchemaCompareItem item : result.getItems()) {
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.getKind() == SchemaCompareItem.Kind.FOREIGN_KEY && child.getTarget() instanceof DBSEntityAssociation target
                    && getForeignKeyId(target).equals(getForeignKeyId(key))) {
                    return child;
                }
            }
        }
        return null;
    }

    /**
     * Leaves a column as it is when a foreign key connects it with a column of another type or length after the script, as one
     * that stays: the key, dropped for the change, could not be made again.
     */
    private void keepReferencedTypes(@NotNull List<ColumnChange> changes) throws DBException {
        boolean kept;
        do {
            Map<String, String> types = new HashMap<>();
            for (ColumnChange change : changes) {
                types.put(getColumnId(change.table, change.column.getName()), change.change.typeAfter());
            }
            kept = changes.removeIf(change -> keptColumns.containsKey(change.column));
            for (ColumnChange change : changes) {
                String foreignKey = getUnfitForeignKey(change, types);
                if (foreignKey != null) {
                    keepColumn(change.table, change.column, change.typeAfter, SchemaCompareMessages.script_column_change_refused,
                        List.of(OBSTACLE_FOREIGN_KEY + " " + foreignKey)); //$NON-NLS-1$
                    kept = true;
                    break;
                }
            }
        } while (kept);
    }

    /**
     * The foreign key that can't connect the changed column with the type its other column has then, or null.
     */
    @Nullable
    private String getUnfitForeignKey(@NotNull ColumnChange change, @NotNull Map<String, String> typesAfter) throws DBException {
        if (!change.change.isRefusedBy(OBSTACLE_FOREIGN_KEY, null)) {
            return null;
        }
        List<DBSEntityAssociation> keys = new ArrayList<>(SchemaComparer.getForeignKeys(monitor, change.table));
        keys.addAll(getReferencingKeys(change.table));
        for (DBSEntityAssociation key : keys) {
            SchemaCompareItem item = findForeignKeyItem(key);
            DBSEntity owner = key.getParentObject();
            DBSEntity referenced = key.getAssociatedEntity();
            if (owner == null || referenced == null || item != null && item.isSelected() && !item.isUnread()
                && item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
                continue;
            }
            List<String> columns = SchemaComparer.getColumnNames(monitor, key);
            List<String> referencedColumns = SchemaComparer.getReferencedColumnNames(monitor, key);
            for (int i = 0; i < Math.min(columns.size(), referencedColumns.size()); i++) {
                String type = getTypeAfter(owner, columns.get(i), typesAfter);
                String referencedType = getTypeAfter(referenced, referencedColumns.get(i), typesAfter);
                String id = getColumnId(change.table, change.column.getName());
                if ((id.equals(getColumnId(owner, columns.get(i))) || id.equals(getColumnId(referenced, referencedColumns.get(i))))
                    && type != null && referencedType != null
                    && !SchemaComparer.normalizeType(type).equals(SchemaComparer.normalizeType(referencedType))) {
                    return owner.getName() + "." + key.getName(); //$NON-NLS-1$
                }
            }
        }
        return null;
    }

    @Nullable
    private String getTypeAfter(@NotNull DBSEntity table, @NotNull String column, @NotNull Map<String, String> typesAfter) throws DBException {
        String type = typesAfter.get(getColumnId(table, column));
        if (type != null) {
            return type;
        }
        for (DBSEntityAttribute attribute : SchemaComparer.getColumns(monitor, table)) {
            if (attribute.getName().equalsIgnoreCase(column)) {
                return attribute.getFullTypeName();
            }
        }
        return null;
    }

    @NotNull
    private static String getColumnId(@NotNull DBSEntity table, @NotNull String column) {
        return getTableId(table) + ' ' + column.toLowerCase(Locale.ROOT);
    }

    /**
     * The indexes of the target table that the script drops for their own items, alone or with their key: they are gone when
     * the columns change.
     */
    @NotNull
    private Set<DBSObject> getDroppedIndexes(@NotNull SchemaCompareItem item) throws DBException {
        Set<DBSObject> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SchemaCompareItem child : item.getChildren()) {
            if (!isScripted(child) || child.getTarget() == null) {
                continue;
            }
            boolean changed = child.getStatus() == SchemaCompareItem.Status.DIFFERENT;
            if (changed && child.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith)) {
                continue;
            }
            // One that the target can't have in its new form stays (keepTargetKey)
            switch (child.getKind()) {
                case PRIMARY_KEY, UNIQUE_KEY -> {
                    DBSTableIndex index = findKeyIndex((DBSEntityConstraint) child.getTarget());
                    if (index != null && (!changed || noteKeyNotIndexable(getSourceTable(child), (DBSEntityConstraint) requireSource(child),
                        child.getKind() == SchemaCompareItem.Kind.PRIMARY_KEY ? CLAUSE_PRIMARY_KEY : CLAUSE_UNIQUE, true) == null)) {
                        dropped.add(index);
                    }
                }
                case INDEX -> {
                    if (!changed || createIndex(getTargetTableName(child), getSourceTable(child), (DBSTableIndex) requireSource(child), null).getType()
                        != DBEPersistAction.ActionType.COMMENT) {
                        dropped.add(child.getTarget());
                    }
                }
                default -> {
                }
            }
        }
        return dropped;
    }

    /**
     * The index of a target key: the one the model knows, or that of its name (MySQL and MariaDB).
     */
    @Nullable
    private DBSTableIndex findKeyIndex(@NotNull DBSEntityConstraint key) throws DBException {
        DBSTableIndex known = SchemaComparer.getKeyIndex(key);
        if (known != null || !(key.getParentObject() instanceof DBSTable table)) {
            return known;
        }
        for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
            if (index.getName().equals(key.getName())) {
                return index;
            }
        }
        return null;
    }

    /**
     * What an index has the column for, null when it doesn't use it.
     */
    @Nullable
    private SQLServerColumnChange.Use getUse(@NotNull DBSTableIndex index, @NotNull DBSEntityAttribute column) throws DBException {
        String condition = SchemaComparer.getIndexCondition(monitor, index);
        // The server writes a condition's columns in brackets
        if (condition != null && condition.toLowerCase(Locale.ROOT)
            .contains("[" + column.getName().toLowerCase(Locale.ROOT).replace("]", "]]") + "]")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            return SQLServerColumnChange.Use.CONDITION;
        }
        if (getIndexKeys(index).contains(column.getName())) {
            return SQLServerColumnChange.Use.KEY;
        }
        return SchemaComparer.getColumnNames(monitor, index).contains(column.getName()) ? SQLServerColumnChange.Use.INCLUDED : null;
    }

    /**
     * Whether the index's rows fit the server's largest key after the change: a row that doesn't makes CREATE INDEX fail.
     */
    private boolean fitsIndexKey(
        @NotNull DBSTable table,
        @NotNull DBSTableIndex index,
        @NotNull DBSEntityAttribute changedColumn,
        @NotNull SQLServerColumnChange change
    ) throws DBException {
        List<String> keys = getIndexKeys(index);
        int others = 0;
        for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, table)) {
            if (column != changedColumn && keys.contains(column.getName())) {
                others += SQLServerColumnChange.getKeyBytes(column.getFullTypeName());
            }
        }
        return change.fitsKey(others);
    }

    /**
     * Puts the drops and creates of a table's indexes ({@link #planColumnChanges}) right around the changes of its columns: a script
     * that stops leaves as little as possible without its indexes.
     */
    private void remakeIndexes(@NotNull DBSObject table, @NotNull List<DBEPersistAction> columnChanges) throws DBException {
        Map<DBSTableIndex, String> indexes = remadeIndexes.get(table);
        if (indexes == null) {
            return;
        }
        List<DBEPersistAction> drops = new ArrayList<>();
        drops.add(comment(NLS.bind(SchemaCompareMessages.script_column_indexes_remade, table.getName(),
            String.join(", ", indexes.keySet().stream().map(DBSObject::getName).toList())))); //$NON-NLS-1$
        for (Map.Entry<DBSTableIndex, String> index : indexes.entrySet()) {
            delete(getManager(index.getKey().getClass(), DBEObjectMaker.class), index.getKey(), drops);
            columnChanges.add(new SQLDatabasePersistAction("Create index", index.getValue())); //$NON-NLS-1$
        }
        columnChanges.addAll(0, drops);
    }

    /**
     * Changes the collation of a column that has one, on MySQL and MariaDB with its character set. SQL Server gets a note: it
     * refuses the change while a key, an index or a constraint uses the column.
     */
    private void changeCollation(
        @NotNull PropertySourceEditable properties,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute targetColumn,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        String name = targetColumn.getParentObject().getName() + "." + targetColumn.getName(); //$NON-NLS-1$
        if (getEditableProperty(properties, targetColumn, PROP_COLLATION) == null) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_collation, new Object[] {name,
                SchemaComparer.getCollationName(targetColumn), SchemaComparer.getCollationName(sourceColumn)})));
            return;
        }
        String oldCharset = getCharsetName(targetColumn);
        setCollation(properties, sourceColumn, targetColumn, List.of(PROP_COLLATION), notes);
        String newCharset = getCharsetName(targetColumn);
        if (newCharset != null && !newCharset.equals(oldCharset)) {
            notes.add(comment(NLS.bind(FULL_CHARSETS.contains(newCharset) ? SchemaCompareMessages.script_charset_widened
                : SchemaCompareMessages.script_charset_narrowed, new Object[] {name, oldCharset, newCharset})));
        }
    }

    @Nullable
    private String getCharsetName(@NotNull DBSEntityAttribute column) throws DBException {
        return SchemaComparer.readProperty(monitor, column, List.of(PROP_CHARSET)) instanceof DBPNamedObject charset ? charset.getName() : null;
    }

    /**
     * Sets an existing column's collation to what a new column of the table would get ({@link #defineCollation}).
     *
     * @param ids the driver's property is one of these
     */
    private void setCollation(
        @NotNull PropertySourceEditable properties,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute targetColumn,
        @NotNull List<String> ids,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        DBSEntityAttribute lookup = createColumn(targetColumn.getParentObject());
        if (lookup == null) {
            return;
        }
        defineCollation(lookup, targetColumn.getParentObject(), sourceColumn, notes);
        String collation = SchemaComparer.getCollationName(lookup);
        if (collation == null || collation.equalsIgnoreCase(SchemaComparer.getCollationName(targetColumn))) {
            return;
        }
        Object value = SchemaComparer.readProperty(monitor, lookup, ids);
        for (String id : ids) {
            if (setProperty(properties, targetColumn, id, value)) {
                return;
            }
        }
    }

    /**
     * Changes the type of an existing column with the first editable type property of its driver. A user type is the one
     * found in the target ({@code userType}): the data source's lookup by name knows the system types only on some drivers.
     */
    private boolean setColumnType(
        @NotNull PropertySourceEditable properties,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute targetColumn,
        @Nullable DBSDataType userType
    ) throws DBException {
        String fullType = getTargetType(sourceColumn);
        if (setProperty(properties, targetColumn, PROP_FULL_TYPE_NAME, fullType)) {
            return true;
        }
        String typeName = SQLUtils.stripColumnTypeModifiers(fullType);
        boolean typeSet = false;
        ObjectPropertyDescriptor dataTypeProperty = getEditableProperty(properties, targetColumn, PROP_DATA_TYPE);
        if (dataTypeProperty != null) {
            DBSDataType dataType = userType != null ? userType : DBUtils.resolveDataType(monitor, targetDataSource, typeName);
            if (dataType != null && dataTypeProperty.getDataType().isInstance(dataType)) {
                properties.setPropertyValue(monitor, targetColumn, dataTypeProperty, dataType);
                typeSet = true;
            }
        }
        if (!typeSet) {
            typeSet = setProperty(properties, targetColumn, PROP_TYPE_NAME, typeName);
        }
        if (!typeSet) {
            return false;
        }
        Long maxLength = sourceColumn.getMaxLength();
        Integer precision = sourceColumn.getPrecision();
        Integer scale = sourceColumn.getScale();
        if (!result.isSameDialect() && !fullType.contains("(")) { //$NON-NLS-1$
            // The mapped type has no digits: those of the source column would make another type of it
            precision = null;
            scale = null;
        } else if (!result.isSameDialect()
            && createColumn(targetColumn.getParentObject()) instanceof DBSTypedObjectExt3 typed3 && typed3 instanceof DBSTypedObject sized) {
            // The mapped type has the size in the target's terms. The driver reads it, as for a new column: only it knows
            // which property the 3 of datetime2(3) and the MAX of nvarchar(MAX) belong to
            typed3.setFullTypeName(fullType);
            maxLength = sized.getMaxLength();
            precision = sized.getPrecision();
            scale = sized.getScale();
        }
        setProperty(properties, targetColumn, PROP_MAX_LENGTH, maxLength);
        setProperty(properties, targetColumn, PROP_PRECISION, precision);
        setProperty(properties, targetColumn, PROP_SCALE, scale);
        return true;
    }

    @Nullable
    private ObjectPropertyDescriptor getEditableProperty(@NotNull PropertySourceEditable properties, @NotNull Object object, @NotNull String id) {
        if (properties.getProperties().length == 0) {
            properties.collectProperties();
        }
        return properties.getProperty(id) instanceof ObjectPropertyDescriptor property && property.isEditable(object) ? property : null;
    }

    /**
     * Sets a property through the object's manager (a change command for a saved object); false if the driver has no
     * such editable property.
     */
    private boolean setProperty(@NotNull PropertySourceEditable properties, @NotNull Object object, @NotNull String id, @Nullable Object value) {
        ObjectPropertyDescriptor property = getEditableProperty(properties, object, id);
        if (property == null) {
            return false;
        }
        properties.setPropertyValue(monitor, object, property, value);
        return true;
    }

    /**
     * {@link #setProperty} for a property that the driver may hide, when its value changes.
     */
    private void setHiddenProperty(@NotNull PropertySourceEditable properties, @NotNull DBSEntityAttribute column, @NotNull String id, @Nullable Object value)
        throws DBException {
        ObjectPropertyDescriptor property = SchemaComparer.findHiddenProperty(properties, column, id);
        if (property != null && property.isEditable(column) && !Objects.equals(value, SchemaComparer.readHiddenProperty(monitor, column, id))) {
            properties.setPropertyValue(monitor, column, property, value);
        }
    }

    /**
     * The type text a column of the source gets in the target. A user type is named with its schema, mapped to the
     * target's ({@link #getTargetSchemaType}): PostgreSQL's type text has the schema already, SQL Server's names an alias
     * type without it.
     */
    @NotNull
    private String getTargetType(@NotNull DBSEntityAttribute sourceColumn) throws DBException {
        if (!result.isSameDialect()) {
            return SchemaComparer.mapType(monitor, result.getTarget(), sourceColumn);
        }
        if (SchemaComparer.isMariaDBJson(monitor, sourceColumn)) {
            return SchemaComparer.TYPE_JSON;
        }
        String fullType = sourceColumn.getFullTypeName();
        String schemaType = SchemaComparer.getSchemaTypeName(sourceColumn);
        if (schemaType == null) {
            return fullType;
        }
        if (fullType.contains(schemaType)) {
            return names.remap(fullType);
        }
        int modifiers = fullType.indexOf('(');
        return names.remap(schemaType) + (modifiers == -1 ? "" : fullType.substring(modifiers)); //$NON-NLS-1$
    }

    /**
     * The SQL name, with its schema mapped to the target's, of a source column's user type in the same database type;
     * null for other types and between database types (the data transfer's type mapping applies there).
     */
    @Nullable
    private String getTargetSchemaType(@NotNull DBSEntityAttribute sourceColumn) {
        String schemaType = result.isSameDialect() ? SchemaComparer.getSchemaTypeName(sourceColumn) : null;
        return schemaType == null ? null : names.remap(schemaType);
    }

    /**
     * A new column of the table in a context of its own, which is undone with the others; null when the driver can't
     * add one there.
     */
    @Nullable
    private DBSEntityAttribute createColumn(@NotNull DBSEntity table) throws DBException {
        SQLObjectEditor<DBSEntityAttribute, DBSEntity> columnManager = getColumnManager(table.getClass());
        if (columnManager == null || !columnManager.canCreateObject(table)) {
            return null;
        }
        return columnManager.createNewObject(monitor, newContext(), table, null, createOptions());
    }

    /**
     * The default a target column gets: the source default (schema names mapped) in the same database type; between
     * types only a literal (a number or a string), an expression gets a note instead.
     */
    @Nullable
    private String getTargetDefault(
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        String value = sourceColumn.getDefaultValue();
        if (CLAUSE_DEFAULT.equals(SchemaComparer.getHiddenDefinition(monitor, sourceColumn))) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_table_created_unread,
                table.getName() + "." + sourceColumn.getName(), CLAUSE_DEFAULT))); //$NON-NLS-1$
            return null;
        }
        if (CommonUtils.isEmptyTrimmed(value) || isGeneratedCopy(sourceColumn)) {
            // Oracle has the expression of a virtual column as its default
            return null;
        }
        if (result.isSameDialect()) {
            String text = names.remap(value);
            return DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId()) && !isMariaDB(targetDataSource)
                ? getMySQLDefault(sourceColumn.getFullTypeName(), text) : text;
        }
        if (sourceColumn.isAutoGenerated() || SchemaComparer.getComputedExpression(monitor, sourceColumn) != null) {
            // Oracle has the expression of a virtual column as its default
            return null;
        }
        if (SchemaComparer.normalizeDefault(value).isEmpty()) {
            // MariaDB reports NULL for every column without a default
            return null;
        }
        String literal = SchemaComparer.toLiteral(value);
        if (literal != null) {
            return literal;
        }
        notes.add(comment(NLS.bind(SchemaCompareMessages.script_default_not_copied,
            table.getName() + "." + sourceColumn.getName(), value))); //$NON-NLS-1$
        return null;
    }

    /**
     * {@code ON NULL} of an Oracle default as the target takes it, or null. Another database type has nothing like it, and an
     * older Oracle knows only a part of it or none: a new column of the target tells, so that only the driver knows the
     * versions. A comment names what is left out.
     *
     * @param table  the table that the comment names
     * @param column the target's column. A new one tells itself and has the value then
     */
    @Nullable
    private String resolveDefaultOnNull(
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull DBSEntityAttribute column,
        @NotNull List<DBEPersistAction> notes
    ) throws DBException {
        String onNull = SchemaComparer.readDefaultOnNull(monitor, sourceColumn);
        if (onNull == null) {
            return null;
        }
        String taken = null;
        DBSEntityAttribute lookup = !result.isSameDialect() ? null : column.isPersisted() ? createColumn(column.getParentObject()) : column;
        if (lookup instanceof DBSTypedObjectExt2 typed2) {
            // A column that takes NULL has none
            typed2.setRequired(true);
            setHiddenProperty(new PropertySourceEditable(newContext(), lookup, lookup), lookup, SchemaComparer.PROP_DEFAULT_ON_NULL, onNull);
            taken = SchemaComparer.readDefaultOnNull(monitor, lookup);
        }
        if (!onNull.equals(taken)) {
            notes.add(comment(NLS.bind(SchemaCompareMessages.script_on_update_not_copied, table.getName() + "." + sourceColumn.getName(), //$NON-NLS-1$
                taken == null ? CLAUSE_DEFAULT + " " + onNull : onNull.substring(taken.length()).strip()))); //$NON-NLS-1$
        }
        return taken;
    }

    /**
     * A default of MySQL or MariaDB as MySQL takes it: an expression only in parentheses, which MariaDB leaves out around a
     * function. Told by what is a literal: a list of the functions would never be complete.
     */
    @NotNull
    private static String getMySQLDefault(@NotNull String type, @NotNull String value) {
        String text = value.strip();
        boolean plain = MYSQL_TYPE_WITHOUT_LITERAL.matcher(type).matches()
            ? text.equalsIgnoreCase(SQLConstants.NULL_VALUE)
            : MYSQL_LITERAL.matcher(text).matches() || MYSQL_NOW.matcher(text).matches() && MYSQL_TYPE_OF_NOW.matcher(type).matches();
        return plain || text.startsWith("(") && SchemaComparer.isWrapped(text) ? text : "(" + text + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    //////////////////////////////////////////////////////////
    // Keys and indexes (standard SQL)

    /**
     * The quoted target names of source columns: the matched target column's name, else the name a new column gets.
     */
    @NotNull
    private String getTargetColumnList(@NotNull DBSEntity sourceTable, @NotNull List<String> sourceColumnNames) throws DBException {
        List<String> quoted = new ArrayList<>();
        for (String sourceName : sourceColumnNames) {
            DBSEntityAttribute column = getTargetColumn(sourceTable, sourceName);
            quoted.add(targetDataSource.getSQLDialect().getQuotedObjectName(column != null ? column.getName() : names.getTargetName(sourceName)));
        }
        return String.join(", ", quoted); //$NON-NLS-1$
    }

    /**
     * The column of the matched target table that a source column's name means, or null (a new table, a new column).
     */
    @Nullable
    private DBSEntityAttribute getTargetColumn(@NotNull DBSEntity sourceTable, @NotNull String sourceName) throws DBException {
        DBSEntity targetTable = result.getTargetTable(sourceTable);
        if (targetTable == null) {
            return null;
        }
        DBSEntityAttribute found = null;
        for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, targetTable)) {
            if (column.getName().equals(sourceName)) {
                return column;
            }
            if (found == null && column.getName().equalsIgnoreCase(sourceName)) {
                found = column;
            }
        }
        return found;
    }

    /**
     * The comment for a key the target can't have, null for one it can ({@link #noteNotIndexable}).
     *
     * @param kept the target's own key stays in its place
     */
    @Nullable
    private DBEPersistAction noteKeyNotIndexable(
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntityConstraint key,
        @NotNull String clause,
        boolean kept
    ) throws DBException {
        List<String> columnNames = SchemaComparer.getColumnNames(monitor, key);
        boolean primary = CLAUSE_PRIMARY_KEY.equals(clause);
        return noteNotIndexable(sourceTable, clause, columnNames, getNotIndexableColumns(sourceTable, columnNames, "", !primary), //$NON-NLS-1$
            kept ? SchemaCompareMessages.script_key_not_indexable_kept
                : primary ? SchemaCompareMessages.script_primary_key_not_indexable : SchemaCompareMessages.script_key_not_indexable);
    }

    /**
     * Whether SQL Server refuses a foreign key between the tables as the target has them after the script: only one of them is
     * memory-optimized, or the referenced one alone loses its rows ({@code SCHEMA_ONLY}).
     */
    private boolean isRefusedInMemory(@NotNull DBSEntity sourceTable, @NotNull DBSEntity referenced) throws DBException {
        if (!isBetweenSQLServers()) {
            return false;
        }
        String durability = getDurabilityInTarget(sourceTable);
        String referencedDurability = getDurabilityInTarget(referenced);
        return (durability == null) != (referencedDurability == null)
            || SchemaComparer.DURABILITY_SCHEMA_ONLY.equals(referencedDurability) && !referencedDurability.equals(durability);
    }

    /**
     * That of the matching table, which the script doesn't change, or of the source's table, which the script makes as it is.
     */
    @Nullable
    private String getDurabilityInTarget(@NotNull DBSEntity sourceTable) throws DBException {
        DBSEntity targetTable = result.getTargetTable(sourceTable);
        return SchemaComparer.getMemoryDurability(monitor, targetTable != null ? targetTable : sourceTable);
    }

    /**
     * {@link #noteKeyNotIndexable} for a foreign key: its columns and the referenced ones, as the script leaves out a key of those.
     */
    @Nullable
    private DBEPersistAction noteForeignKeyNotIndexable(@NotNull DBSEntity sourceTable, @NotNull DBSEntityAssociation key, boolean kept) throws DBException {
        List<String> columnNames = SchemaComparer.getColumnNames(monitor, key);
        List<String> columns = new ArrayList<>(getNotIndexableColumns(sourceTable, columnNames, "", false)); //$NON-NLS-1$
        DBSEntity referenced = key.getAssociatedEntity();
        if (referenced != null && isRefusedInMemory(sourceTable, referenced)) {
            return comment(NLS.bind(SchemaCompareMessages.script_foreign_key_in_memory, getNoteName(key), referenced.getName()));
        }
        // A table of another schema stays as it is, and its columns are not compared
        if (referenced != null && referenced.getParentObject() == result.getSource()) {
            columns.addAll(getNotIndexableColumns(referenced, SchemaComparer.getReferencedColumnNames(monitor, key), referenced.getName() + ".", false)); //$NON-NLS-1$
        }
        return noteNotIndexable(sourceTable, CLAUSE_FOREIGN_KEY, columnNames, columns,
            kept ? SchemaCompareMessages.script_key_not_indexable_kept : SchemaCompareMessages.script_key_not_indexable);
    }

    /**
     * {@link #noteKeyNotIndexable} for an index. Its included columns can have any type.
     */
    @Nullable
    private DBEPersistAction noteIndexNotIndexable(@NotNull DBSEntity sourceTable, @NotNull DBSTableIndex index, boolean kept) throws DBException {
        List<String> columnNames = getIndexKeys(index);
        return noteNotIndexable(sourceTable, (index.isUnique() ? CLAUSE_UNIQUE + " " : "") + CLAUSE_INDEX + " " + index.getName(), columnNames, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            getNotIndexableColumns(sourceTable, columnNames, "", true), //$NON-NLS-1$
            kept ? SchemaCompareMessages.script_key_not_indexable_kept : SchemaCompareMessages.script_key_not_indexable);
    }

    @Nullable
    private DBEPersistAction noteNotIndexable(
        @NotNull DBSEntity sourceTable,
        @NotNull String clause,
        @NotNull List<String> columnNames,
        @NotNull List<String> notIndexable,
        @NotNull String message
    ) {
        return notIndexable.isEmpty() ? null : comment(NLS.bind(message, new Object[] {sourceTable.getName(),
            clause + " (" + String.join(", ", columnNames) + ")", String.join(", ", notIndexable)})); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * The source columns, with their types in the target, that the target can't have in a key or index. None in the same database
     * type, where the source has them.
     *
     * @param prefix goes before each name
     * @param index  an index or unique key, which MariaDB makes on a text or binary column too, unlike a primary or foreign key
     */
    @NotNull
    private List<String> getNotIndexableColumns(
        @NotNull DBSEntity sourceTable,
        @NotNull List<String> columnNames,
        @NotNull String prefix,
        boolean index
    ) throws DBException {
        Set<String> types = TYPES_NOT_INDEXABLE.get(targetDataSource.getSQLDialect().getDialectId());
        if (result.isSameDialect() || types == null || index && isMariaDB(targetDataSource)) {
            return List.of();
        }
        List<String> found = new ArrayList<>();
        for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, sourceTable)) {
            if (!columnNames.contains(column.getName())) {
                continue;
            }
            String type = getTypeInTarget(sourceTable, column);
            String name = SQLUtils.stripColumnTypeModifiers(type).toLowerCase(Locale.ROOT);
            if (types.contains(name.substring(name.lastIndexOf('.') + 1)) || type.toLowerCase(Locale.ROOT).endsWith(MODIFIER_MAX)) {
                found.add(prefix + column.getName() + " " + type); //$NON-NLS-1$
            }
        }
        return found;
    }

    /**
     * The type a source column has in the target after the script: the target column's, when the script doesn't change it.
     */
    @NotNull
    private String getTypeInTarget(@NotNull DBSEntity sourceTable, @NotNull DBSEntityAttribute sourceColumn) throws DBException {
        DBSEntityAttribute targetColumn = getTargetColumn(sourceTable, sourceColumn.getName());
        if (targetColumn == null) {
            return getTargetType(sourceColumn);
        }
        return getColumnsOfChangedType().contains(targetColumn) ? getTargetType(sourceColumn) : targetColumn.getFullTypeName();
    }

    @NotNull
    private Set<DBSObject> getColumnsOfChangedType() {
        if (columnsOfChangedType == null) {
            columnsOfChangedType = Collections.newSetFromMap(new IdentityHashMap<>());
            for (SchemaCompareItem item : result.getItems()) {
                for (SchemaCompareItem child : item.getChildren()) {
                    if (child.getKind() != SchemaCompareItem.Kind.COLUMN || !child.isSelected() || child.getTarget() == null) {
                        continue;
                    }
                    for (SchemaCompareItem.Difference difference : child.getDifferences()) {
                        if (difference.property() == SchemaCompareItem.Property.TYPE) {
                            columnsOfChangedType.add(child.getTarget());
                        }
                    }
                }
            }
        }
        return columnsOfChangedType;
    }

    /**
     * Whether the MySQL driver's server is MariaDB: they share the dialect.
     */
    static boolean isMariaDB(@NotNull DBPDataSource dataSource) {
        String version = dataSource.getInfo().getDatabaseProductVersion();
        return version != null && version.toLowerCase(Locale.ROOT).contains("mariadb"); //$NON-NLS-1$
    }

    /**
     * The target name of a table a source foreign key refers to: its matched target table, a table of the compared
     * schema by its target name, or a table of another schema as it is.
     */
    @NotNull
    private String getTargetTableName(@NotNull DBSEntity sourceTable) {
        DBSEntity targetTable = result.getTargetTable(sourceTable);
        if (targetTable != null) {
            return DBUtils.getObjectFullName(targetTable, DBPEvaluationContext.DDL);
        }
        if (sourceTable.getParentObject() == result.getSource()) {
            return names.qualify(names.getTargetName(sourceTable.getName()));
        }
        return DBUtils.getObjectFullName(sourceTable, DBPEvaluationContext.DDL);
    }

    /**
     * The phase of a key's statement: a clustered key ({@link SchemaComparer#getKeyIndex}) is the table's clustered index,
     * made before the other keys and indexes ({@link #addClusteredIndexes}).
     */
    @NotNull
    private List<DBEPersistAction> getKeyPhase(@NotNull DBSEntityConstraint key) {
        DBSTableIndex keyIndex = SchemaComparer.getKeyIndex(key);
        return keyIndex != null && SchemaComparer.isClustered(keyIndex) ? addClusteredIndexes : addKeys;
    }

    /**
     * {@code ALTER TABLE … ADD [CONSTRAINT <name>] PRIMARY KEY|UNIQUE (…)}; in the same database type a key with its own
     * index ({@link SchemaComparer#getKeyIndex}: SQL Server) as the source driver declares it ({@link #getKeyDeclaration}).
     *
     * @param replaced the index of the target's key that this one replaces
     */
    @NotNull
    private DBEPersistAction addKey(
        @NotNull String tableName,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntityConstraint key,
        @Nullable DBSTableIndex replaced,
        @NotNull String clause
    ) throws DBException {
        DBEPersistAction note = noteKeyNotIndexable(sourceTable, key, clause, false);
        if (note != null) {
            return note;
        }
        String declaration = getKeyDeclaration(sourceTable, key);
        if (declaration != null) {
            return new SQLDatabasePersistAction("Add " + clause, "ALTER TABLE " + tableName + " ADD " + declaration); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        StringBuilder sql = new StringBuilder("ALTER TABLE ").append(tableName).append(" ADD "); //$NON-NLS-1$ //$NON-NLS-2$
        appendConstraintName(sql, sourceTable, key);
        sql.append(clause).append(" (").append(getTargetColumnList(sourceTable, SchemaComparer.getColumnNames(monitor, key))).append(")"); //$NON-NLS-1$ //$NON-NLS-2$
        sql.append(getIndexCommentClause(findKeyIndex(sourceTable, key), replaced));
        return new SQLDatabasePersistAction("Add " + clause, sql.toString()); //$NON-NLS-1$
    }

    /**
     * MySQL has the description of an index in its declaration, and no statement that changes it alone. The source's, or from
     * another product the one that the target's index has ({@link #describeRemade}).
     */
    @NotNull
    private String getIndexCommentClause(@Nullable DBSTableIndex index, @Nullable DBSTableIndex replaced) throws DBException {
        DBSTableIndex described = result.isSameDialect() ? index : replaced;
        if (described == null || !DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId())) {
            return ""; //$NON-NLS-1$
        }
        String description = readNewDescription(described);
        return description == null ? "" : " COMMENT " + SQLUtils.quoteString(described, description); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The source key's declaration by its driver's manager, as the source table's DDL writes it: in the same database type,
     * for a key whose index says part of it (SQL Server {@code PRIMARY KEY NONCLUSTERED}, {@code UNIQUE CLUSTERED}, a
     * column's {@code DESC}, the key's {@code ON <data space>} apart from a partitioned table). The standard form loses
     * those: the server then makes the key by its defaults (a primary key clustered, which fails with 1902 next to the
     * table's own clustered index). The data space names the database's, which the same database type has by that name;
     * the columns are the source's, which the target table's are in the same database type. Null for any other key, and
     * when the driver has no declaration for it.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    private String getKeyDeclaration(@NotNull DBSEntity sourceTable, @NotNull DBSEntityConstraint key) throws DBException {
        if (!result.isSameDialect() || SchemaComparer.getKeyIndex(key) == null) {
            return null;
        }
        SQLObjectEditor<DBSEntityConstraint, DBSEntity> keyManager = getManager(key.getClass(), SQLObjectEditor.class);
        if (keyManager == null) {
            return null;
        }
        Map<String, Object> options = new HashMap<>();
        options.put(DBPScriptObject.OPTION_COMPOSITE_OBJECT, sourceTable);
        DBPScriptObject.DDLTarget ddlTarget = addTarget(options);
        try {
            String declaration = keyManager.makeCreateCommand(key, options).getNestedDeclaration(monitor, sourceTable, options);
            noteOptionsLeftOut(key, ddlTarget, addKeys);
            return CommonUtils.isEmpty(declaration) ? null : declaration;
        } catch (DBRuntimeException e) {
            // The declaration couldn't read the key's columns or data space (SQLObjectEditor.ColumnsReadException)
            if (e.getCause() instanceof DBException cause) {
                throw cause;
            }
            throw e;
        }
    }

    /**
     * {@code CONSTRAINT <name> } in the same database type when the source table's own definition declares the key by that
     * name; otherwise the target names it, as it names a key declared without one. A name from the catalog is not always
     * one the database takes back: the MySQL family reports every primary key as {@code PRIMARY} and does not accept that
     * name (MariaDB 1280), Oracle reports {@code SYS_C…} for an unnamed constraint; their definitions declare neither.
     * Between types the target names it too (names generated by one database, such as SQL Server {@code PK__…}, mean
     * nothing in another).
     */
    private void appendConstraintName(@NotNull StringBuilder sql, @NotNull DBSEntity sourceTable, @NotNull DBSEntityConstraint key) {
        if (result.isSameDialect() && !CommonUtils.isEmpty(key.getName()) && isDeclaredName(sourceTable, key.getName())) {
            sql.append("CONSTRAINT ").append(targetDataSource.getSQLDialect().getQuotedObjectName(key.getName())).append(' '); //$NON-NLS-1$
        }
    }

    /**
     * Whether somebody named the key. Not for a name that H2 made up, which another table of the target can have already.
     * Else whether the source table's definition has {@code CONSTRAINT <name>} or {@code KEY <name>} (MySQL writes a unique
     * key as {@code UNIQUE KEY `name` (…)}), the name plain or in one of the dialect's identifier quotes. A table without
     * a definition keeps its key names.
     */
    private boolean isDeclaredName(@NotNull DBSEntity sourceTable, @NotNull String name) {
        if (SchemaComparer.isMadeName(sourceTable, name)) {
            return false;
        }
        if (!tableDefinitions.containsKey(sourceTable)) {
            String definition = null;
            try {
                definition = SchemaComparer.readDefinition(monitor, sourceTable);
            } catch (DBException e) {
                log.debug("Can't read the definition of " + getFullName(sourceTable), e); //$NON-NLS-1$
            }
            tableDefinitions.put(sourceTable, definition);
        }
        String definition = tableDefinitions.get(sourceTable);
        if (definition == null) {
            return true;
        }
        List<String> forms = new ArrayList<>();
        forms.add(Pattern.quote(name));
        String[][] quotes = SQLUtils.getDialectFromObject(sourceTable).getIdentifierQuoteStrings();
        if (quotes != null) {
            for (String[] quote : quotes) {
                forms.add(Pattern.quote(quote[0] + name + quote[1]));
            }
        }
        // The name must end there: "pk" is not declared by "CONSTRAINT pk_orders"
        return Pattern.compile("\\b(?:CONSTRAINT|KEY)\\s+(?:" + String.join("|", forms) + ")(?![\\w$#])", Pattern.CASE_INSENSITIVE) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            .matcher(definition).find();
    }

    /**
     * Adds a CHECK of the source, after the columns that it reads. By its own name if the source declares one: not when the
     * target has a constraint of that name already, which would stop the script there.
     *
     * @param targetTable null for a new table
     */
    private void addCheck(
        @NotNull String tableName,
        @Nullable DBSEntity targetTable,
        @NotNull DBSEntity sourceTable,
        @NotNull SchemaComparer.Check check
    ) throws DBException {
        DBSEntityConstraint constraint = Objects.requireNonNull(check.constraint());
        if (!isStateInTarget(check)) {
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_not_copied, tableName, check.describe())));
            return;
        }
        if (isBackslashMisread(check)) {
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_backslash, tableName, check.describe())));
            return;
        }
        DBSEntityAttribute sourceColumn = SchemaComparer.getCheckColumn(monitor, constraint);
        if (sourceColumn != null) {
            addColumnCheck(tableName, Objects.requireNonNull(targetTable), sourceColumn, check);
            return;
        }
        // One that is off is turned off by its name
        String name = isCheckOff(check) || isDeclaredCheckName(sourceTable, constraint) ? constraint.getName() : null;
        if (name != null && isConstraintNameTaken(targetTable, name)) {
            if (isCheckOff(check)) {
                addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_not_copied, tableName, check.describe())));
                return;
            }
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_name_taken, tableName, name)));
            name = null;
        }
        addNew(constraint, addKeys, new SQLDatabasePersistAction("Add CHECK", //$NON-NLS-1$
            "ALTER TABLE " + tableName + getAddCheckClause(name, check))); //$NON-NLS-1$
        addDisabling(tableName, name, check);
    }

    /**
     * Adds the CHECK of a MariaDB column to the column of that name. Its name is that of the column, so a constraint of the table
     * can be in its way.
     */
    private void addColumnCheck(
        @NotNull String tableName,
        @NotNull DBSEntity targetTable,
        @NotNull DBSEntityAttribute sourceColumn,
        @NotNull SchemaComparer.Check check
    ) throws DBException {
        String name = names.getTargetName(sourceColumn.getName());
        DBSEntityAttribute column = addedColumns.get(sourceColumn);
        if (column == null) {
            for (DBSEntityAttribute targetColumn : SchemaComparer.getColumns(monitor, targetTable)) {
                if (targetColumn.getName().equalsIgnoreCase(name) && !isColumnDropped(targetColumn)) {
                    column = targetColumn;
                }
            }
        }
        if (column == null || isConstraintNameTaken(targetTable, name) || !isColumnCheck(column, "")) { //$NON-NLS-1$
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_not_copied, tableName, check.describe())));
            return;
        }
        setColumnCheck(column, names.remap(check.condition()), addKeys);
    }

    /**
     * Takes away the CHECK of a MariaDB column that only the target has, or whose condition reads a column that the script drops.
     * Before the columns are changed: the statement has the whole definition of the column, which must be the old one there.
     */
    private void dropColumnCheck(@NotNull SchemaCompareItem item, @NotNull DBSEntityConstraint check) throws DBException {
        DBSEntityAttribute column = SchemaComparer.getCheckColumn(monitor, check);
        if (column == null) {
            return;
        }
        boolean dropped = item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET;
        SchemaComparer.Check targetCheck = SchemaComparer.readCheck(monitor, check);
        if (!dropped && !isColumnOfCheckDropped(getTargetTable(item), targetCheck)) {
            return;
        }
        if (dropped && isColumnDropped(column)) {
            // Goes with its column
            droppedColumnChecks.add(check);
            return;
        }
        if (!isColumnCheck(column, targetCheck.condition())) {
            if (dropped) {
                droppedColumnChecks.add(check);
                dropKeys.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_table, getNoteName(column), CLAUSE_CHECK)));
            }
            return;
        }
        droppedColumnChecks.add(check);
        if (!dropped) {
            dropKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_dropped_first, getTargetTableName(item), check.getName())));
        }
        setColumnCheck(column, "", dropKeys); //$NON-NLS-1$
    }

    /**
     * Whether the definition of the column on the server has this CHECK, empty for none: the list of the constraints can have it
     * under another name, and the statement would take away one that the user wasn't told of.
     */
    private boolean isColumnCheck(@NotNull DBSEntityAttribute column, @NotNull String condition) throws DBException {
        try {
            return SchemaComparer.readHiddenProperty(monitor, column, PROP_CHECK_CONDITION) instanceof String actual
                && SchemaComparer.normalizeExpression(actual).equals(SchemaComparer.normalizeExpression(condition));
        } catch (DBException e) {
            SchemaComparer.checkRefused(monitor, e, column);
            return false;
        }
    }

    /**
     * Writes the definition of a column with another CHECK, empty for none.
     */
    private void setColumnCheck(@NotNull DBSEntityAttribute column, @NotNull String condition, @NotNull List<DBEPersistAction> phase)
        throws DBException {
        // The script has made a new column by then
        Map<DBPSaveableObject, String> marked = new IdentityHashMap<>();
        try {
            markPersisted(column, marked);
            DBECommandContext context = newContext();
            setHiddenProperty(new PropertySourceEditable(context, column, column), column, PROP_CHECK_CONDITION, condition);
            render(context, new HashMap<>(), phase);
        } finally {
            unmarkPersisted(marked);
        }
    }

    /**
     * The CHECK in the definition of a MariaDB column that the script can write.
     */
    @Nullable
    private DBSEntityConstraint getColumnCheck(@NotNull DBSEntity table, @NotNull DBSEntityAttribute column) throws DBException {
        for (SchemaComparer.Check check : SchemaComparer.getWritableChecks(monitor, table)) {
            if (check.constraint() != null && SchemaComparer.getCheckColumn(monitor, check.constraint()) == column) {
                return check.constraint();
            }
        }
        return null;
    }

    private static boolean isCheckOff(@NotNull SchemaComparer.Check check) {
        return check.state() != null && check.state().contains(SchemaComparer.CHECK_STATE_NOCHECK);
    }

    /**
     * Turns the new CHECK of a SQL Server table off, which its declaration can't.
     */
    private void addDisabling(@NotNull String tableName, @Nullable String name, @NotNull SchemaComparer.Check check) {
        if (isCheckOff(check)) {
            addKeys.add(new SQLDatabasePersistAction("Disable CHECK", "ALTER TABLE " + tableName + " " + SchemaComparer.CHECK_STATE_NOCHECK //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + " " + targetDataSource.getSQLDialect().getQuotedObjectName(Objects.requireNonNull(name)))); //$NON-NLS-1$
        }
    }

    /**
     * Whether somebody named the constraint: the driver knows it (SQL Server), or the table's definition has the name.
     */
    private boolean isDeclaredCheckName(@NotNull DBSEntity table, @NotNull DBSObject constraint) throws DBException {
        Object systemNamed = SchemaComparer.readHiddenProperty(monitor, constraint, PROP_SYSTEM_NAMED);
        return systemNamed == null ? isDeclaredName(table, constraint.getName()) : !Boolean.TRUE.equals(systemNamed);
    }

    /**
     * Makes a CHECK of the target like the source's, under the target's name. The old one goes only after the server took the new
     * one, so that rows that the new one refuses don't leave the table without any: in one statement where the server takes both,
     * else added under another name first. One that reads a column that the script drops can't wait for that.
     */
    private void changeCheck(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntityConstraint source,
        @NotNull DBSEntityConstraint target
    ) throws DBException {
        SchemaComparer.Check check = SchemaComparer.readCheck(monitor, source);
        String table = getTargetTableName(item);
        if (!isStateInTarget(check)) {
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_not_copied, table, check.describe())));
            changeDescription(item, null);
            return;
        }
        if (isBackslashMisread(check)) {
            addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_backslash, table, check.describe())));
            return;
        }
        DBSEntityAttribute column = SchemaComparer.getCheckColumn(monitor, target);
        if (column != null) {
            if (droppedColumnChecks.contains(target) || isColumnCheck(column, SchemaComparer.readCheck(monitor, target).condition())) {
                setColumnCheck(column, names.remap(check.condition()), addKeys);
            } else {
                addKeys.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_table, getNoteName(column), CLAUSE_CHECK)));
            }
            return;
        }
        String name = target.getName();
        String alter = "ALTER TABLE " + table; //$NON-NLS-1$
        String drop = getDropCheckClause(target);
        String dialect = targetDataSource.getSQLDialect().getDialectId();
        String add = getAddCheckClause(name, check);
        if (isColumnOfCheckDropped(getTargetTable(item), SchemaComparer.readCheck(monitor, target))) {
            dropKeys.add(comment(NLS.bind(SchemaCompareMessages.script_check_dropped_first, table, name)));
            dropKeys.add(new SQLDatabasePersistAction("Drop CHECK", alter + drop)); //$NON-NLS-1$
            addKeys.add(new SQLDatabasePersistAction("Add CHECK", alter + add)); //$NON-NLS-1$
            addDisabling(table, name, check);
        } else if (DIALECT_POSTGRESQL.equals(dialect) || DIALECT_MYSQL.equals(dialect)) {
            addKeys.add(new SQLDatabasePersistAction("Change CHECK", alter + drop + "," + add)); //$NON-NLS-1$ //$NON-NLS-2$
        } else {
            // A name that the server made up is not worth keeping
            String temporaryName = isCheckOff(check) || isDeclaredCheckName(getTargetTable(item), target) ? getFreeCheckName() : null;
            addKeys.add(new SQLDatabasePersistAction("Add CHECK", alter + getAddCheckClause(temporaryName, check))); //$NON-NLS-1$
            addDisabling(table, temporaryName, check);
            addKeys.add(new SQLDatabasePersistAction("Drop CHECK", alter + drop)); //$NON-NLS-1$
            if (temporaryName == null) {
                // The server names the new one: there is nothing to describe it by
                changeDescription(item, new Replacement(getAddCheckClause(null, check), true));
                return;
            } else {
                addKeys.add(new SQLDatabasePersistAction("Rename CHECK", DIALECT_SQLSERVER.equals(dialect) //$NON-NLS-1$
                    // Of the target's database, as the names of the tables: the script can run in another one
                    ? "EXEC " + DBUtils.getQuotedIdentifier(Objects.requireNonNull(result.getTarget().getParentObject())) + ".sys.sp_rename " //$NON-NLS-1$ //$NON-NLS-2$
                        + quoteText(DBUtils.getQuotedIdentifier(result.getTarget()) + "." + temporaryName) + ", " //$NON-NLS-1$ //$NON-NLS-2$
                        + quoteText(name) + ", N'OBJECT'" //$NON-NLS-1$
                    : alter + " RENAME CONSTRAINT " + temporaryName + " TO " + DBUtils.getQuotedIdentifier(target))); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        changeDescription(item, new Replacement(add, true));
    }

    @NotNull
    private static String quoteText(@NotNull String text) {
        return "N'" + text.replace("'", "''") + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * Whether the target's session would read the condition as another one. MySQL and MariaDB give it with backslash escapes in every
     * sql_mode, but read them in the mode of the session: with NO_BACKSLASH_ESCAPES the CHECK is made without an error, and refuses
     * other rows.
     */
    private boolean isBackslashMisread(@NotNull SchemaComparer.Check check) throws DBException {
        if (!DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId()) || check.condition().indexOf('\\') < 0) {
            return false;
        }
        if (backslashEscapes == null) {
            try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Read sql_mode")) {
                String mode = JDBCUtils.queryString(session, "SELECT @@sql_mode"); //$NON-NLS-1$
                backslashEscapes = mode == null || !mode.contains("NO_BACKSLASH_ESCAPES"); //$NON-NLS-1$
            } catch (SQLException e) {
                throw new DBDatabaseException(e, targetDataSource);
            }
        }
        return !backslashEscapes;
    }

    /**
     * Whether the target server knows what follows the condition of the CHECK: without it the constraint would be another one.
     */
    private boolean isStateInTarget(@NotNull SchemaComparer.Check check) {
        return check.state() != null && (!DIALECT_POSTGRESQL.equals(targetDataSource.getSQLDialect().getDialectId())
            || !check.state().contains(STATE_NOT_ENFORCED) || targetDataSource.getInfo().getDatabaseVersion().getMajor() >= 18);
    }

    private boolean isColumnOfCheckDropped(@NotNull DBSEntity table, @NotNull SchemaComparer.Check check) throws DBException {
        for (DBSEntityAttribute column : SchemaComparer.getColumns(monitor, table)) {
            if (isColumnDropped(column) && check.isColumnUsed(column)) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private String getAddCheckClause(@Nullable String name, @NotNull SchemaComparer.Check check) {
        String condition = names.remap(check.condition());
        boolean sqlServer = DIALECT_SQLSERVER.equals(targetDataSource.getSQLDialect().getDialectId());
        String state = CommonUtils.notEmpty(check.state());
        StringBuilder sql = new StringBuilder();
        if (sqlServer && state.contains(CLAUSE_NOCHECK)) {
            // Also for one that is off: its rows are not checked in the source either
            sql.append(' ').append(SchemaComparer.CHECK_STATE_WITH_NOCHECK);
        }
        sql.append(" ADD "); //$NON-NLS-1$
        if (name != null) {
            sql.append("CONSTRAINT ").append(targetDataSource.getSQLDialect().getQuotedObjectName(name)).append(' '); //$NON-NLS-1$
        }
        sql.append(CLAUSE_CHECK).append(' ');
        if (sqlServer && state.contains(SchemaComparer.CHECK_STATE_NOT_FOR_REPLICATION)) {
            sql.append(SchemaComparer.CHECK_STATE_NOT_FOR_REPLICATION).append(' ');
        }
        if (DIALECT_POSTGRESQL.equals(targetDataSource.getSQLDialect().getDialectId())) {
            // Its text has the parentheses of the clause
            sql.append(condition);
        } else {
            sql.append('(').append(condition);
            if (condition.contains("--")) { //$NON-NLS-1$
                // Oracle keeps the comments of a condition: one at its end would take the parenthesis
                sql.append('\n');
            }
            sql.append(')');
        }
        if (!sqlServer && !state.isEmpty()) {
            sql.append(' ').append(state);
        }
        return sql.toString();
    }

    /**
     * MySQL knows DROP CONSTRAINT three releases later than CHECK constraints.
     */
    @NotNull
    private String getDropCheckClause(@NotNull DBSObject check) {
        return (DIALECT_MYSQL.equals(targetDataSource.getSQLDialect().getDialectId()) && !isMariaDB(targetDataSource)
            ? " DROP CHECK " : " DROP CONSTRAINT ") + DBUtils.getQuotedIdentifier(check); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private String getFreeCheckName() throws DBException {
        String name;
        do {
            name = PREFIX_CHECK + ++lastCheckNumber;
        } while (isConstraintNameTaken(null, name));
        return name;
    }

    /**
     * Whether a constraint that the script leaves in the target has this name. PostgreSQL and MariaDB have a name once in a table,
     * MySQL once among the CHECK constraints of the schema, the others once among all constraints of the schema, SQL Server also
     * among its tables and views.
     *
     * @param table null for a new table
     */
    private boolean isConstraintNameTaken(@Nullable DBSEntity table, @NotNull String name) throws DBException {
        String dialect = targetDataSource.getSQLDialect().getDialectId();
        Set<String> taken;
        if (DIALECT_POSTGRESQL.equals(dialect) || isMariaDB(targetDataSource)) {
            taken = table == null ? Set.of() : getConstraintNames(List.of(table), false);
        } else {
            if (schemaConstraintNames == null) {
                // Reads the whole schema at once: the comparison read only the tables of both sides, one by one
                DBSObjectContainer target = result.getTarget();
                target.cacheStructure(monitor, DBSObjectContainer.STRUCT_ASSOCIATIONS);
                List<DBSEntity> tables = new ArrayList<>();
                for (DBSObject child : CommonUtils.safeCollection(target.getChildren(monitor))) {
                    if (child instanceof DBSEntity entity) {
                        tables.add(entity);
                    }
                }
                schemaConstraintNames = getConstraintNames(tables, DIALECT_MYSQL.equals(dialect));
                if (DIALECT_SQLSERVER.equals(dialect)) {
                    tables.forEach(entity -> schemaConstraintNames.add(entity.getName().toLowerCase(Locale.ROOT)));
                }
            }
            taken = schemaConstraintNames;
        }
        return taken.contains(name.toLowerCase(Locale.ROOT));
    }

    @NotNull
    private Set<String> getConstraintNames(@NotNull List<DBSEntity> tables, boolean checksOnly) throws DBException {
        Set<DBSObject> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SchemaCompareItem item : result.getItems()) {
            for (SchemaCompareItem child : item.getChildren()) {
                // A changed CHECK keeps its name, a changed key is dropped first
                if (isScripted(child) && (child.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET
                    || child.getKind() != SchemaCompareItem.Kind.CHECK && !child.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith))) {
                    dropped.add(child.getTarget());
                }
            }
            if (isScripted(item) && item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
                dropped.add(item.getTarget());
            }
        }
        Set<String> constraintNames = new HashSet<>();
        for (DBSEntity table : tables) {
            if (dropped.contains(table)) {
                continue;
            }
            List<DBSEntityConstraint> constraints = SchemaComparer.readConstraints(monitor, table);
            if (!checksOnly) {
                constraints.addAll(CommonUtils.safeCollection(table.getAssociations(monitor)));
            }
            for (DBSEntityConstraint constraint : constraints) {
                if (!dropped.contains(constraint) && (!checksOnly || constraint.getConstraintType() == DBSEntityConstraintType.CHECK)) {
                    constraintNames.add(constraint.getName().toLowerCase(Locale.ROOT));
                }
            }
        }
        return constraintNames;
    }

    @NotNull
    private DBEPersistAction addForeignKey(@NotNull String tableName, @NotNull DBSEntity sourceTable, @NotNull DBSEntityAssociation key) throws DBException {
        DBEPersistAction note = noteForeignKeyNotIndexable(sourceTable, key, false);
        if (note != null) {
            return note;
        }
        DBSEntity referenced = key.getAssociatedEntity();
        if (referenced == null) {
            return comment(NLS.bind(SchemaCompareMessages.script_foreign_key_unread, getNoteName(key)));
        }
        if (result.isFilteredTable(referenced)) {
            return comment(NLS.bind(SchemaCompareMessages.script_foreign_key_filtered, getNoteName(key), referenced.getName()));
        }
        StringBuilder sql = new StringBuilder("ALTER TABLE ").append(tableName).append(" ADD "); //$NON-NLS-1$ //$NON-NLS-2$
        appendConstraintName(sql, sourceTable, key);
        noteLostRules(sourceTable, key);
        return addForeignKey(sql, getTargetColumnList(sourceTable, SchemaComparer.getColumnNames(monitor, key)), getTargetTableName(referenced),
            getTargetColumnList(referenced, SchemaComparer.getReferencedColumnNames(monitor, key)), key);
    }

    /**
     * Says before the statement which rules of the source the key doesn't get ({@link SchemaComparer#getTargetRule}).
     */
    private void noteLostRules(@NotNull DBSEntity sourceTable, @NotNull DBSEntityAssociation key) throws DBException {
        if (!(key instanceof DBSTableForeignKey foreignKey)) {
            return;
        }
        StringBuilder lost = new StringBuilder();
        if (!SchemaComparer.isSameRule(foreignKey.getDeleteRule(), SchemaComparer.getTargetRule(targetDataSource, foreignKey, true))) {
            appendRule(lost, CLAUSE_ON_DELETE, foreignKey.getDeleteRule());
        }
        if (!SchemaComparer.isSameRule(foreignKey.getUpdateRule(), SchemaComparer.getTargetRule(targetDataSource, foreignKey, false))) {
            appendRule(lost, CLAUSE_ON_UPDATE, foreignKey.getUpdateRule());
        }
        if (!lost.isEmpty()) {
            String name = sourceTable.getName() + " (" + String.join(", ", SchemaComparer.getColumnNames(monitor, key)) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            addForeignKeys.add(comment(NLS.bind(SchemaCompareMessages.script_foreign_key_rule_lost, name, lost.toString().trim())));
        }
    }

    /**
     * A target foreign key as it is ({@code ALTER TABLE … ADD [CONSTRAINT <name>] FOREIGN KEY …}), to make it again after
     * the script dropped it ({@link #addDependentForeignKeys}): the target's own names, and its name when its table's
     * definition declares it ({@link #isDeclaredName}). Called before the drop, which takes it out of that definition.
     */
    @NotNull
    private DBEPersistAction addOwnForeignKey(@NotNull DBSEntityAssociation key) throws DBException {
        DBSEntity table = key.getParentObject();
        DBSEntity referenced = key.getAssociatedEntity();
        List<String> referencedColumns = SchemaComparer.getReferencedColumnNames(monitor, key);
        if (table == null || referenced == null || referencedColumns.isEmpty()) {
            return comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(key)));
        }
        StringBuilder sql = new StringBuilder("ALTER TABLE ").append(DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL)).append(" ADD "); //$NON-NLS-1$ //$NON-NLS-2$
        if (!CommonUtils.isEmpty(key.getName()) && isDeclaredName(table, key.getName())) {
            sql.append("CONSTRAINT ").append(targetDataSource.getSQLDialect().getQuotedObjectName(key.getName())).append(' '); //$NON-NLS-1$
        }
        return addForeignKey(sql, quoteColumns(SchemaComparer.getColumnNames(monitor, key)),
            DBUtils.getObjectFullName(referenced, DBPEvaluationContext.DDL), quoteColumns(referencedColumns), key);
    }

    @NotNull
    private DBEPersistAction addForeignKey(
        @NotNull StringBuilder sql,
        @NotNull String columns,
        @NotNull String referencedTable,
        @NotNull String referencedColumns,
        @NotNull DBSEntityAssociation key
    ) {
        sql.append("FOREIGN KEY (").append(columns).append(") REFERENCES ").append(referencedTable) //$NON-NLS-1$ //$NON-NLS-2$
            .append(" (").append(referencedColumns).append(")"); //$NON-NLS-1$ //$NON-NLS-2$
        if (key instanceof DBSTableForeignKey foreignKey) {
            appendRule(sql, CLAUSE_ON_DELETE, SchemaComparer.getTargetRule(targetDataSource, foreignKey, true));
            appendRule(sql, CLAUSE_ON_UPDATE, SchemaComparer.getTargetRule(targetDataSource, foreignKey, false));
        }
        return new SQLDatabasePersistAction("Add foreign key", sql.toString()); //$NON-NLS-1$
    }

    @NotNull
    private String quoteColumns(@NotNull List<String> columnNames) {
        List<String> quoted = new ArrayList<>();
        for (String name : columnNames) {
            quoted.add(targetDataSource.getSQLDialect().getQuotedObjectName(name));
        }
        return String.join(", ", quoted); //$NON-NLS-1$
    }

    /**
     * The target foreign keys that reference the table, from any schema ({@link DBSEntity#getReferences}).
     */
    @NotNull
    private List<DBSEntityAssociation> getReferencingKeys(@NotNull DBSEntity table) throws DBException {
        List<DBSEntityAssociation> keys = new ArrayList<>();
        for (DBSEntityAssociation association : CommonUtils.safeCollection(table.getReferences(monitor))) {
            if (association.getConstraintType() == DBSEntityConstraintType.FOREIGN_KEY && association instanceof DBSEntityReferrer
                && !DBUtils.isHiddenObject(association)) {
                keys.add(association);
            }
        }
        return keys;
    }

    /**
     * Drops the target foreign keys that depend on what the selected items drop or change, before those drops, and makes
     * them again after the keys ({@link #addForeignKeys}). A foreign key depends on the key or index it references, on
     * its referenced table, and on the type of the columns at both its ends: the servers refuse to drop or change those
     * under it (SQL Server 3725, 3723, 3726, 5074; PostgreSQL "other objects depend on it"; MariaDB 1553, 1451, 1832,
     * 1833), and the script never writes CASCADE. Read here, before the items' drops change the model.
     * <ul>
     *     <li>A foreign key whose own item is selected is left to it (unless it wasn't read, see
     *     {@link SchemaCompareItem#isUnread}): the item drops it and, when it differs, makes the source's. One whose table
     *     the script drops is dropped here (the tables go after the keys) and not made again; a self-reference of a dropped
     *     table goes with it.</li>
     *     <li>Made again from the source's definition when its item has one (the target's may not fit the new key), from
     *     its own definition when the source has it the same (no item) or what it depends on is made again. Otherwise (it
     *     depends on something dropped for good and is not in the source) a comment says it is not made again.</li>
     *     <li>A foreign key of a table outside the compared schema (found through the referenced table) is handled alike:
     *     left in place, it would stop the script at the change it blocks.</li>
     *     <li>A target that takes keys in CREATE TABLE only ({@link #keysInCreateTable}) can't make one again, and its script
     *     changes no key or column type: only what it drops for good takes the foreign key with it.</li>
     * </ul>
     */
    private void addDependentForeignKeys() throws DBException {
        Map<String, SchemaCompareItem> tableItems = new HashMap<>();
        Map<String, SchemaCompareItem> foreignKeyItems = new HashMap<>();
        for (SchemaCompareItem item : result.getItems()) {
            if (item.getKind() != SchemaCompareItem.Kind.TABLE || item.getTarget() == null) {
                continue;
            }
            tableItems.put(getTableId(item.getTarget()), item);
            for (SchemaCompareItem child : item.getChildren()) {
                if (child.getKind() == SchemaCompareItem.Kind.FOREIGN_KEY && child.getTarget() instanceof DBSEntityAssociation key) {
                    foreignKeyItems.put(getForeignKeyId(key), child);
                }
            }
        }
        // The foreign keys by id, and whether all they depend on is made again
        Map<String, DBSEntityAssociation> dependent = new LinkedHashMap<>();
        Map<String, Boolean> remade = new HashMap<>();
        for (SchemaCompareItem item : result.getItems()) {
            if (!item.isSelected() || item.getKind() != SchemaCompareItem.Kind.TABLE || !(item.getTarget() instanceof DBSEntity table)) {
                continue;
            }
            if (item.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET) {
                for (DBSEntityAssociation key : getReferencingKeys(table)) {
                    if (key.getParentObject() != table) {
                        addDependent(dependent, remade, key, false);
                    }
                }
                continue;
            }
            List<DBSEntityAssociation> references = null;
            for (DBSTableIndex index : remadeIndexes.getOrDefault(table, Map.of()).keySet()) {
                references = references != null ? references : getReferencingKeys(table);
                for (DBSEntityAssociation key : references) {
                    if (key.getReferencedConstraint() == index
                        || toLowerCase(SchemaComparer.getReferencedColumnNames(monitor, key)).equals(toLowerCase(getIndexKeys(index)))) {
                        addDependent(dependent, remade, key, true);
                    }
                }
            }
            for (SchemaCompareItem child : item.getChildren()) {
                if (!isScripted(child) || child.getTarget() == null || child.getStatus() == SchemaCompareItem.Status.ONLY_IN_SOURCE
                    || keptColumns.containsKey(child.getTarget())) {
                    continue;
                }
                boolean kept = child.getStatus() == SchemaCompareItem.Status.DIFFERENT;
                if (keysInCreateTable && (kept || isHeldByKey(child.getKind(), child.getTarget()))) {
                    continue;
                }
                switch (child.getKind()) {
                    case PRIMARY_KEY, UNIQUE_KEY, INDEX -> {
                        // A key or index whose description or options alone differ stays (changeDescription, changeIndexOptions)
                        if (kept && child.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith)) {
                            continue;
                        }
                        DBSEntityConstraint dropped = (DBSEntityConstraint) child.getTarget();
                        List<String> columns = SchemaComparer.getColumnNames(monitor, dropped);
                        references = references != null ? references : getReferencingKeys(table);
                        for (DBSEntityAssociation key : references) {
                            List<String> referenced = SchemaComparer.getReferencedColumnNames(monitor, key);
                            if (key.getReferencedConstraint() == dropped || toLowerCase(referenced).equals(toLowerCase(columns))
                                || isPrefix(referenced, columns) && isPartialReference(key, referenced)) {
                                addDependent(dependent, remade, key, kept);
                            }
                        }
                    }
                    case COLUMN -> {
                        // A column the script drops, or whose type or collation it changes; a nullability change passes under a
                        // foreign key
                        if (kept && child.getDifferences().stream().noneMatch(d -> d.property() == SchemaCompareItem.Property.TYPE)
                            && !isCollationChanged(child)) {
                            continue;
                        }
                        String column = child.getTarget().getName().toLowerCase(Locale.ROOT);
                        references = references != null ? references : getReferencingKeys(table);
                        for (DBSEntityAssociation key : references) {
                            if (toLowerCase(SchemaComparer.getReferencedColumnNames(monitor, key)).contains(column)) {
                                addDependent(dependent, remade, key, kept);
                            }
                        }
                        for (DBSEntityAssociation key : SchemaComparer.getForeignKeys(monitor, table)) {
                            if (toLowerCase(SchemaComparer.getColumnNames(monitor, key)).contains(column)) {
                                addDependent(dependent, remade, key, kept);
                            }
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        for (Map.Entry<String, DBSEntityAssociation> entry : dependent.entrySet()) {
            DBSEntityAssociation key = entry.getValue();
            SchemaCompareItem keyItem = foreignKeyItems.get(entry.getKey());
            if (keyItem != null && keyItem.isSelected() && !keyItem.isUnread()) {
                continue;
            }
            SchemaCompareItem tableItem = key.getParentObject() == null ? null : tableItems.get(getTableId(key.getParentObject()));
            boolean onlyInTarget = tableItem != null && tableItem.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET;
            if (onlyInTarget && tableItem.isSelected()) {
                drop(SchemaCompareItem.Kind.FOREIGN_KEY, key);
                continue;
            }
            if (key.getAssociatedEntity() == null
                || DBSPartiallyRead.isUnread(key.getParentObject(), DBSPartiallyRead.Part.FOREIGN_KEY, key)) {
                // It could not be made again: it stays, and the server refuses the change if the key is in its way
                heldForeignKeys.add(key);
                dropForeignKeys.add(comment(NLS.bind(SchemaCompareMessages.script_foreign_key_held, getNoteName(key))));
                continue;
            }
            DBEPersistAction action = null;
            if (keysInCreateTable) {
                dropForeignKeys.add(comment(NLS.bind(SchemaCompareMessages.script_foreign_key_not_remade, getNoteName(key))));
            } else if (keyItem != null && !keyItem.isUnread() && keyItem.getSource() instanceof DBSEntityAssociation sourceKey
                && noteForeignKeyNotIndexable(getSourceTable(keyItem), sourceKey, false) == null) {
                action = addForeignKey(getTargetTableName(keyItem), getSourceTable(keyItem), sourceKey);
            } else if (remade.get(entry.getKey()) || keyItem == null && !onlyInTarget && isInTarget(key.getParentObject())
                || keyItem != null && keyItem.getSource() != null) {
                // The last one: the target can't have the source's key (noteNotIndexable), or the source's wasn't read; its own stays
                action = addOwnForeignKey(key);
            } else {
                dropForeignKeys.add(comment(NLS.bind(SchemaCompareMessages.script_foreign_key_not_remade, getFullName(key))));
            }
            drop(SchemaCompareItem.Kind.FOREIGN_KEY, key);
            if (action != null) {
                addForeignKeys.add(action);
                describeRemade(key, key, action.getScript());
            }
        }
    }

    private static void addDependent(
        @NotNull Map<String, DBSEntityAssociation> dependent,
        @NotNull Map<String, Boolean> remade,
        @NotNull DBSEntityAssociation key,
        boolean kept
    ) {
        String id = getForeignKeyId(key);
        dependent.putIfAbsent(id, key);
        remade.merge(id, kept, Boolean::logicalAnd);
    }

    /**
     * Whether a table is in the compared target schema (the foreign keys of others are found through the tables they
     * reference).
     */
    private boolean isInTarget(@Nullable DBSEntity table) {
        DBSObject container = table == null ? null : table.getParentObject();
        return container != null && (container == result.getTarget() || getTableId(container).equals(getTableId(result.getTarget())));
    }

    @NotNull
    private static String getTableId(@NotNull DBSObject table) {
        return DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL);
    }

    @NotNull
    private static String getForeignKeyId(@NotNull DBSEntityAssociation key) {
        DBSEntity table = key.getParentObject();
        return (table == null ? "" : getTableId(table)) + ' ' + key.getName(); //$NON-NLS-1$
    }

    @NotNull
    private static Set<String> toLowerCase(@NotNull List<String> names) {
        Set<String> lower = new HashSet<>();
        for (String name : names) {
            lower.add(name.toLowerCase(Locale.ROOT));
        }
        return lower;
    }

    /**
     * Whether the key's first columns are these, in this order (case ignored).
     */
    static boolean isPrefix(@NotNull List<String> columns, @NotNull List<String> keyColumns) {
        if (columns.isEmpty() || columns.size() > keyColumns.size()) {
            return false;
        }
        for (int i = 0; i < columns.size(); i++) {
            if (!columns.get(i).equalsIgnoreCase(keyColumns.get(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a foreign key references part of a key or index (MySQL, MariaDB): no primary key, unique key or unique index
     * of the referenced table has its referenced columns. The server then needs an index that begins with them, whichever
     * key the driver names as the referenced one. Elsewhere a foreign key references a whole unique key or index, and the
     * keys that only begin with its columns are not its.
     */
    private boolean isPartialReference(@NotNull DBSEntityAssociation key, @NotNull List<String> referencedColumns) throws DBException {
        DBSEntity referenced = key.getAssociatedEntity();
        if (referenced == null) {
            return false;
        }
        return !hasUniqueKey(referenced, toLowerCase(referencedColumns));
    }

    /**
     * Whether a primary key, unique key or unique index of the table has these columns (in lower case).
     */
    private boolean hasUniqueKey(@NotNull DBSEntity entity, @NotNull Set<String> columns) throws DBException {
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(entity.getConstraints(monitor))) {
            if (constraint.getConstraintType().isUnique() && toLowerCase(SchemaComparer.getColumnNames(monitor, constraint)).equals(columns)) {
                return true;
            }
        }
        if (entity instanceof DBSTable table) {
            for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                if (index.isUnique() && toLowerCase(SchemaComparer.getColumnNames(monitor, index)).equals(columns)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void appendRule(@NotNull StringBuilder sql, @NotNull String prefix, @Nullable DBSForeignKeyModifyRule rule) {
        // NO ACTION (no clause) is the default everywhere
        if (rule != null && !CommonUtils.isEmpty(rule.getClause())) {
            sql.append(prefix).append(rule.getClause());
        }
    }

    /**
     * Makes an index of a table: a clustered index goes before the other indexes of the script, an index made on another
     * index ({@code DBSTableIndex.getBaseIndex}) after them; the order of the others stays. Returns the statement (a changed
     * index's description is checked against it).
     *
     * @param replaced the target's index that this one replaces, null for a new one
     */
    @NotNull
    private DBEPersistAction addTableIndex(
        @NotNull String tableName,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSTableIndex index,
        @Nullable DBSTableIndex replaced
    ) throws DBException {
        DBEPersistAction action = createIndex(tableName, sourceTable, index, replaced);
        List<DBEPersistAction> phase = SchemaComparer.isClustered(index) ? addClusteredIndexes
            : index.getBaseIndex(monitor) != null ? addDependentIndexes : addIndexes;
        if (!result.isSameDialect() && action.getType() != DBEPersistAction.ActionType.COMMENT && !SchemaComparer.hasIncludedColumns(targetDataSource)) {
            List<String> included = SchemaComparer.getIncludedColumns(monitor, index).stream().map(DBSObject::getName).toList();
            if (!included.isEmpty()) {
                phase.add(comment(NLS.bind(SchemaCompareMessages.script_index_included_columns,
                    sourceTable.getName() + "." + index.getName(), String.join(", ", included)))); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        phase.add(action);
        return action;
    }

    /**
     * Says before the drop of a changed index that the target may hold rows its unique index refuses: the target's index allows
     * them, as one that has the source's included columns among its keys. The index can't be made then, and the old one is gone.
     */
    private void noteUniqueIndexKeys(@NotNull DBSTableIndex source, @NotNull DBSTableIndex target) throws DBException {
        if (result.isSameDialect() || !source.isUnique()) {
            return;
        }
        List<String> sourceKeys = getIndexKeys(source);
        if (!target.isUnique() || !toLowerCase(sourceKeys).containsAll(toLowerCase(getIndexKeys(target)))) {
            dropIndexes.add(comment(NLS.bind(SchemaCompareMessages.script_unique_index_keys, getFullName(target), String.join(", ", sourceKeys)))); //$NON-NLS-1$
        }
    }

    /**
     * The names of an index's columns without the included ones.
     */
    @NotNull
    private List<String> getIndexKeys(@NotNull DBSTableIndex index) throws DBException {
        List<DBSTableIndexColumn> included = SchemaComparer.getIncludedColumns(monitor, index);
        List<String> keys = new ArrayList<>();
        for (DBSTableIndexColumn column : CommonUtils.safeCollection(index.getAttributeReferences(monitor))) {
            if (!included.contains(column)) {
                keys.add(column.getName());
            }
        }
        return keys;
    }

    @NotNull
    private DBEPersistAction createIndex(
        @NotNull String tableName,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSTableIndex index,
        @Nullable DBSTableIndex replaced
    ) throws DBException {
        if (result.isSameDialect()) {
            Map<String, Object> options = new HashMap<>();
            DBPScriptObject.DDLTarget ddlTarget = addTarget(options);
            String definition = SchemaComparer.readDefinition(monitor, index, options);
            // That of a memory-optimized table is ALTER TABLE … ADD INDEX
            if (definition != null
                && (definition.regionMatches(true, 0, "CREATE", 0, 6) || SchemaComparer.getMemoryDurability(monitor, sourceTable) != null)) { //$NON-NLS-1$
                noteOptionsLeftOut(index, ddlTarget, addIndexes);
                return new SQLDatabasePersistAction("Create index", names.remap(definition)); //$NON-NLS-1$
            }
        }
        String condition = SchemaComparer.getIndexCondition(monitor, index);
        if (condition != null) {
            // Without it the index takes other rows, and a unique one refuses rows of the source
            return comment(NLS.bind(index.isUnique() ? SchemaCompareMessages.script_unique_index_condition : SchemaCompareMessages.script_index_condition,
                getFullName(index), condition.replaceAll("\\s+", " "))); //$NON-NLS-1$ //$NON-NLS-2$
        }
        DBEPersistAction note = noteIndexNotIndexable(sourceTable, index, false);
        if (note != null) {
            return note;
        }
        if (SchemaComparer.hasUnknownParts(monitor, index)) {
            return comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(index)));
        }
        List<String> parts = new ArrayList<>();
        List<String> included = new ArrayList<>();
        List<DBSTableIndexColumn> includedColumns = SchemaComparer.getIncludedColumns(monitor, index);
        for (DBSTableIndexColumn column : CommonUtils.safeCollection(index.getAttributeReferences(monitor))) {
            if (column.getAttribute() == null) {
                // An expression: only its own database's definition can say it
                return comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(index)));
            }
            String part = getTargetColumnList(sourceTable, List.of(column.getAttribute().getName()));
            if (includedColumns.contains(column)) {
                included.add(part);
            } else {
                parts.add(column.isAscending() ? part : part + " DESC"); //$NON-NLS-1$
            }
        }
        String sql = "CREATE " + (index.isUnique() ? "UNIQUE " : "") + "INDEX" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            + (result.isSameDialect() && SchemaComparer.isMadeName(index, index.getName()) ? "" //$NON-NLS-1$
                : " " + targetDataSource.getSQLDialect().getQuotedObjectName(getIndexName(sourceTable, index, replaced))) //$NON-NLS-1$
            + " ON " + tableName + " (" + String.join(", ", parts) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        if (!included.isEmpty() && SchemaComparer.hasIncludedColumns(targetDataSource)) {
            sql += " INCLUDE (" + String.join(", ", included) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        sql += getIndexCommentClause(index, replaced);
        return new SQLDatabasePersistAction("Create index", sql); //$NON-NLS-1$
    }

    /**
     * The name of an index in a database of another product. One that replaces an index of the target keeps its name, where names
     * are unique in the schema: the script drops that one first.
     */
    @NotNull
    private String getIndexName(@NotNull DBSEntity sourceTable, @NotNull DBSTableIndex index, @Nullable DBSTableIndex replaced) throws DBException {
        SchemaIndexNames indexNames = result.getIndexNames();
        if (indexNames == null) {
            return names.getTargetName(index.getName());
        }
        return replaced != null ? replaced.getName() : indexNames.getNewName(monitor, sourceTable, index);
    }

    /**
     * The selected index children of a view whose definition is the same: the view stays, and only the changed indexes are
     * dropped (the target's) and made (the source's, as {@link #createIndex} makes a table's). In a view with a clustered
     * index (SQL Server) the clustered index carries the others: they are made only after it, dropping it drops them, and
     * a view has one. So the source's clustered index replaces the target's, and when the target's is dropped the other
     * indexes that stay are dropped first and made again after the new clustered index from the target's own definition
     * (a comment says so). An index left without a clustered index to stand on gets a comment instead of its statement.
     */
    private void changeViewIndexes(@NotNull SchemaCompareItem item) throws DBException {
        List<DBSTableIndex> targetIndexes = SchemaComparer.getViewIndexes(monitor, requireTarget(item));
        boolean clusteredView = targetIndexes.stream().anyMatch(SchemaComparer::isClustered)
            || SchemaComparer.getViewIndexes(monitor, requireSource(item)).stream().anyMatch(SchemaComparer::isClustered);
        Map<DBSObject, SchemaCompareItem> childByTarget = new IdentityHashMap<>();
        List<SchemaCompareItem> changedInPlace = new ArrayList<>();
        // The source's indexes to make, each with its child (the clustered one first)
        List<SchemaCompareItem> created = new ArrayList<>();
        for (SchemaCompareItem child : item.getChildren()) {
            if (child.getStatus() == SchemaCompareItem.Status.DIFFERENT && child.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith)
                && child.getDifferences().stream().anyMatch(d -> d.property() == SchemaCompareItem.Property.OPTIONS)) {
                // It stays, or goes and comes back with the clustered index like one without a difference
                if (child.isSelected()) {
                    changedInPlace.add(child);
                }
                continue;
            }
            if (child.getTarget() != null) {
                childByTarget.put(child.getTarget(), child);
            }
            if (child.isSelected() && child.getStatus() != SchemaCompareItem.Status.ONLY_IN_TARGET) {
                created.add(child);
            }
        }
        created.sort((a, b) -> Boolean.compare(!SchemaComparer.isClustered((DBSTableIndex) requireSource(a)), !SchemaComparer.isClustered((DBSTableIndex) requireSource(b))));
        boolean clusteredCreated = !created.isEmpty() && SchemaComparer.isClustered((DBSTableIndex) requireSource(created.get(0)));
        List<DBSTableIndex> dropped = new ArrayList<>();
        List<DBSTableIndex> kept = new ArrayList<>();
        for (DBSTableIndex index : targetIndexes) {
            SchemaCompareItem child = childByTarget.get(index);
            // A view has one clustered index: the source's replaces the target's
            if (child != null && child.isSelected() || clusteredView && clusteredCreated && SchemaComparer.isClustered(index)) {
                dropped.add(index);
            } else {
                kept.add(index);
            }
        }
        DBSTableIndex droppedClustered = clusteredView ? dropped.stream().filter(SchemaComparer::isClustered).findFirst().orElse(null) : null;
        boolean hasClustered = !clusteredView || clusteredCreated || droppedClustered == null && kept.stream().anyMatch(SchemaComparer::isClustered);
        String viewName = getFullName(requireTarget(item));
        // Dropping the clustered index drops the others: those that stay are dropped first and made again after it from
        // their own definitions, read before the drops change the model
        List<DBSTableIndex> recreated = droppedClustered == null ? List.of() : kept;
        List<DBEPersistAction> recreateActions = new ArrayList<>();
        for (DBSTableIndex index : recreated) {
            String definition = hasClustered ? SchemaComparer.readDefinition(monitor, index) : null;
            if (!hasClustered) {
                recreateActions.add(comment(NLS.bind(SchemaCompareMessages.script_view_index_needs_clustered, viewName, index.getName())));
            } else if (definition != null && definition.regionMatches(true, 0, "CREATE", 0, 6)) { //$NON-NLS-1$
                // The target's own index: no source names to map
                recreateActions.add(new SQLDatabasePersistAction("Create index", definition)); //$NON-NLS-1$
                describeRemade(index, index, definition);
            } else {
                recreateActions.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_create, getFullName(index))));
            }
        }
        if (!recreated.isEmpty() && hasClustered) {
            dropIndexes.add(comment(NLS.bind(SchemaCompareMessages.script_view_indexes_recreated, viewName, droppedClustered.getName())));
        }
        for (DBSTableIndex index : recreated) {
            drop(SchemaCompareItem.Kind.INDEX, index);
        }
        for (DBSTableIndex index : dropped) {
            if (index != droppedClustered) {
                drop(SchemaCompareItem.Kind.INDEX, index);
            }
        }
        if (droppedClustered != null) {
            drop(SchemaCompareItem.Kind.INDEX, droppedClustered);
        }
        for (SchemaCompareItem child : created) {
            DBSTableIndex index = (DBSTableIndex) requireSource(child);
            DBEPersistAction action = hasClustered || SchemaComparer.isClustered(index)
                ? createIndex(getTargetTableName(child), getSourceTable(child), index, null)
                : comment(NLS.bind(SchemaCompareMessages.script_view_index_needs_clustered, viewName, index.getName()));
            addIndexes.add(action);
            if (child.getTarget() != null && action.getType() != DBEPersistAction.ActionType.COMMENT) {
                describeRemade(index, child.getTarget(), action.getScript());
            } else {
                noteDescription(index, action);
            }
        }
        addIndexes.addAll(recreateActions);
        for (SchemaCompareItem child : changedInPlace) {
            changeIndexOptions(child);
            changeDescription(child, null);
        }
    }

    //////////////////////////////////////////////////////////
    // Definitions

    /**
     * The source text the script makes an object with: its definition ({@link SchemaComparer#readDefinition}), or for a
     * view whose DDL writes its indexes after it (it takes {@link DBPScriptObject#OPTION_SKIP_INDEXES}: SQL Server indexed
     * views) that DDL ({@link DBPScriptObject#OPTION_DDL_SOURCE}). Dropping or altering the view drops its indexes, and a
     * view made without them is not the source's: a view that reads it {@code WITH (NOEXPAND)} fails (SQL Server 8171).
     * The compare reads the definition alone, so only the script changes.
     */
    @Nullable
    private String readScriptDefinition(@NotNull DBSObject source) throws DBException {
        return readScriptDefinition(source, new HashMap<>());
    }

    /**
     * {@link #readScriptDefinition(DBSObject)} with other options of the object too.
     */
    @Nullable
    private String readScriptDefinition(@NotNull DBSObject source, @NotNull Map<String, Object> options) throws DBException {
        if (source instanceof DBPScriptObjectExt2 scriptObject && scriptObject.supportsObjectDefinitionOption(DBPScriptObject.OPTION_SKIP_INDEXES)) {
            options.put(DBPScriptObject.OPTION_DDL_SOURCE, true);
            DBPScriptObject.DDLTarget ddlTarget = addTarget(options);
            String definition = SchemaComparer.readDefinition(monitor, source, options);
            noteOptionsLeftOut(source, ddlTarget, addIndexes);
            return definition;
        }
        return SchemaComparer.readDefinition(monitor, source, options);
    }

    /**
     * A view, routine, trigger or sequence from its source definition (same database type only; a note otherwise).
     */
    private void createFromDefinition(@NotNull DBSObject source, @NotNull List<DBEPersistAction> phase) throws DBException {
        if (!result.isSameDialect()) {
            phase.add(comment(NLS.bind(SchemaCompareMessages.script_other_database, getFullName(source))));
            return;
        }
        String definition;
        try {
            definition = readScriptDefinition(source);
        } catch (DBException e) {
            SchemaComparer.checkRefused(monitor, e, source);
            phase.add(noteRefused(source, SchemaComparer.getReason(e)));
            return;
        }
        if (definition == null) {
            phase.add(comment(NLS.bind(SchemaCompareMessages.script_no_definition, getFullName(source))));
            return;
        }
        String missingType = getMissingType(source);
        if (missingType != null) {
            phase.add(comment(NLS.bind(SchemaCompareMessages.script_type_not_found_object, source.getName(), missingType)));
            return;
        }
        // Complex: a body with its own delimiters (the query window keeps it in one statement)
        addNew(source, phase, new SQLDatabasePersistAction("Create " + source.getName(), names.remap(definition), !(source instanceof DBSSequence))); //$NON-NLS-1$
    }

    /**
     * Replaces a changed view, routine or trigger with the source's definition; returns what replaces it, or null when
     * nothing does (a note says why) and the target's object stays.
     */
    @Nullable
    private Replacement replaceDefinition(@NotNull SchemaCompareItem.Kind kind, @NotNull DBSObject source, @NotNull DBSObject target) throws DBException {
        String definition = readScriptDefinition(source);
        if (definition == null) {
            createCode.add(comment(NLS.bind(SchemaCompareMessages.script_no_definition, getFullName(source))));
            return null;
        }
        // Before the drop: the target's object stays when the source's can't be made there
        String missingType = getMissingType(source);
        if (missingType != null) {
            createCode.add(comment(NLS.bind(SchemaCompareMessages.script_type_not_found_object, source.getName(), missingType)));
            return null;
        }
        if (kind == SchemaCompareItem.Kind.VIEW) {
            String statement = replaceViewInPlace(source, target);
            if (statement != null) {
                return new Replacement(statement, false);
            }
        }
        String remapped = names.remap(definition);
        // A view without an in-place statement is dropped first even with CREATE OR REPLACE (see replaceViewInPlace)
        boolean dropped = kind == SchemaCompareItem.Kind.VIEW || !REPLACING_CREATE.matcher(remapped).find();
        if (dropped) {
            drop(kind, target);
        }
        createCode.add(new SQLDatabasePersistAction("Replace " + target.getName(), remapped, true)); //$NON-NLS-1$
        return new Replacement(remapped, dropped);
    }

    /**
     * Replaces a changed view with the statement its driver writes to change the view in place
     * ({@link DBPScriptObject#OPTION_OBJECT_ALTER}: SQL Server {@code ALTER VIEW}, PostgreSQL {@code CREATE OR REPLACE VIEW}),
     * and returns that statement, or null when it didn't. Dropping the view loses what the target has on it (permissions, triggers, comments, rules) and
     * fails while another view reads it. A view whose driver writes no such statement is dropped and made again, as before.
     * A view that can't stay in place is too, after a comment that says why and what is lost: its columns change where the
     * dialect replaces a view only with the same columns ({@code SQLDialect.isViewReplaceKeepingColumns}), or the script
     * drops or changes a table it reads ({@link #tablesChanged}) where the view would block that change
     * ({@code SQLDialect.isTableChangeUnderViewAllowed} off; Oracle keeps the view and the statement, which follows the
     * table changes, makes it valid again).
     * A view whose definition writes objects attached to it ({@link DBPScriptObject#OPTION_DDL_ONLY_ATTACHED_OBJECTS}:
     * PostgreSQL triggers) keeps them when they are the source's; otherwise the target's are dropped and the source's follow.
     */
    @Nullable
    private String replaceViewInPlace(@NotNull DBSObject source, @NotNull DBSObject target) throws DBException {
        if (!(source instanceof DBPScriptObjectExt2 scriptObject) || !scriptObject.supportsObjectDefinitionOption(DBPScriptObject.OPTION_OBJECT_ALTER)) {
            return null;
        }
        Map<String, Object> options = new HashMap<>();
        options.put(DBPScriptObject.OPTION_OBJECT_ALTER, true);
        String statement = readScriptDefinition(source, options);
        if (statement == null) {
            return null;
        }
        // A view the server keeps over the table change is replaced after it (Oracle): dropping it would lose the target's grants
        String changedTable = targetDataSource.getSQLDialect().isTableChangeUnderViewAllowed() ? null : getChangedTableRead(target);
        if (changedTable != null) {
            dropCode.add(comment(NLS.bind(SchemaCompareMessages.script_view_recreated_table, getFullName(target), changedTable)));
            return null;
        }
        if (targetDataSource.getSQLDialect().isViewReplaceKeepingColumns() && !keepsColumns(source, target)) {
            dropCode.add(comment(NLS.bind(SchemaCompareMessages.script_view_recreated_columns, getFullName(target))));
            return null;
        }
        DBEPersistAction attached = replaceAttachedObjects(source, target);
        String remapped = names.remap(statement);
        createCode.add(new SQLDatabasePersistAction("Replace " + target.getName(), remapped, true)); //$NON-NLS-1$
        if (attached != null) {
            createCode.add(attached);
        }
        return remapped;
    }

    /**
     * The name of a table of {@link #tablesChanged} that the target view reads, or null. The view's definition names it:
     * a word of the text, letter case aside. A word that only looks like it (a column, an alias, a comment) counts too,
     * and then the view is made again as before.
     */
    @Nullable
    private String getChangedTableRead(@NotNull DBSObject targetView) throws DBException {
        if (tablesChanged.isEmpty()) {
            return null;
        }
        String definition = SchemaComparer.readDefinition(monitor, targetView);
        for (DBSObject table : tablesChanged) {
            // A definition that can't be read may read any of them
            if (definition == null || Pattern.compile("(?<![\\p{L}\\p{N}_$#@])" + Pattern.quote(table.getName()) + "(?![\\p{L}\\p{N}_$#@])", //$NON-NLS-1$ //$NON-NLS-2$
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(definition).find()) {
                return getFullName(table);
            }
        }
        return null;
    }

    /**
     * Whether the source view has the target view's columns, with the same names and types in the same order, and new
     * columns only after them.
     */
    private boolean keepsColumns(@NotNull DBSObject sourceView, @NotNull DBSObject targetView) throws DBException {
        if (!(sourceView instanceof DBSEntity sourceEntity) || !(targetView instanceof DBSEntity targetEntity)) {
            return false;
        }
        List<DBSEntityAttribute> sourceColumns = SchemaComparer.getColumns(monitor, sourceEntity);
        List<DBSEntityAttribute> targetColumns = SchemaComparer.getColumns(monitor, targetEntity);
        if (targetColumns.size() > sourceColumns.size()) {
            return false;
        }
        for (int i = 0; i < targetColumns.size(); i++) {
            DBSEntityAttribute sourceColumn = sourceColumns.get(i);
            DBSEntityAttribute targetColumn = targetColumns.get(i);
            String sourceSchemaType = SchemaComparer.getSchemaTypeName(sourceColumn);
            String targetSchemaType = SchemaComparer.getSchemaTypeName(targetColumn);
            if (!sourceColumn.getName().equals(targetColumn.getName())
                || !SchemaComparer.normalizeType(names.remap(sourceColumn.getFullTypeName())).equals(SchemaComparer.normalizeType(targetColumn.getFullTypeName()))
                || (sourceSchemaType != null || targetSchemaType != null)
                    && !SchemaComparer.isSameSchemaType(targetDataSource, sourceSchemaType == null ? null : names.remap(sourceSchemaType), targetSchemaType)) {
                return false;
            }
        }
        return true;
    }

    /**
     * For a view replaced in place whose definition writes objects attached to it (PostgreSQL triggers, which the
     * in-place statement leaves on the view): null when the target's are the source's; otherwise the target view's triggers
     * are dropped and the source's attached objects are returned, to follow the view.
     */
    @Nullable
    private DBEPersistAction replaceAttachedObjects(@NotNull DBSObject source, @NotNull DBSObject target) throws DBException {
        if (!(source instanceof DBPScriptObjectExt2 scriptObject) || !scriptObject.supportsObjectDefinitionOption(DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS)
            || !(target instanceof DBSTable targetTable)) {
            return null;
        }
        Map<String, Object> options = new HashMap<>();
        options.put(DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS, true);
        String sourceAttached = SchemaComparer.readDefinition(monitor, source, options);
        String targetAttached = SchemaComparer.readDefinition(monitor, target, new HashMap<>(options));
        String sourceText = sourceAttached == null ? "" : names.unqualify(names.remap(sourceAttached)); //$NON-NLS-1$
        String targetText = targetAttached == null ? "" : names.unqualify(targetAttached); //$NON-NLS-1$
        if (DefinitionText.isSame(targetDataSource, sourceText, targetText)) {
            return null;
        }
        for (DBSTrigger trigger : SchemaComparer.getTriggers(monitor, targetTable)) {
            drop(SchemaCompareItem.Kind.TRIGGER, trigger);
        }
        return sourceAttached == null ? null
            : new SQLDatabasePersistAction("Create triggers of " + target.getName(), names.remap(sourceAttached), true); //$NON-NLS-1$
    }

    /**
     * The first user type (schema mapped, as the definition gets it) that a routine's parameters and result or a
     * sequence name ({@link SchemaComparer#getDefinitionTypeNames}) and the target doesn't have; null when it has them all.
     * The definition would fail there (SQL Server 243, 2715; PostgreSQL "type does not exist"), and a script that stops
     * leaves the statements after it unrun.
     */
    @Nullable
    private String getMissingType(@NotNull DBSObject source) throws DBException {
        for (String schemaType : SchemaComparer.getDefinitionTypeNames(monitor, source)) {
            String targetType = names.remap(schemaType);
            if (!isTypeInTarget(targetType)) {
                return targetType;
            }
        }
        return null;
    }

    /**
     * Whether the target has a user type (its SQL name with the schema), looked up the way a new column's type is
     * ({@link #setUserType}) on a new column of a new target table. A target where the driver can't make them counts as
     * having it: the definition is written as it was.
     */
    private boolean isTypeInTarget(@NotNull String schemaType) throws DBException {
        Boolean found = targetTypes.get(schemaType);
        if (found == null) {
            DBSEntity table = getLookupTable();
            DBSEntityAttribute column = table == null ? null : createColumn(table);
            found = column == null || setUserType(column, schemaType, schemaType);
            targetTypes.put(schemaType, found);
        }
        return found;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private DBSEntity getLookupTable() throws DBException {
        if (!lookupTableMade) {
            lookupTableMade = true;
            DBSObjectContainer target = result.getTarget();
            Class<? extends DBSObject> tableClass = target.getPrimaryChildType(monitor);
            SQLObjectEditor<DBSEntity, DBSObject> tableManager = tableClass == null ? null : getManager(tableClass, SQLObjectEditor.class);
            if (tableManager != null && tableManager.canCreateObject(target)) {
                lookupTable = tableManager.createNewObject(monitor, newContext(), target, null, createOptions());
            }
        }
        return lookupTable;
    }

    /**
     * Sets the target sequence's options to the source's through the target driver's manager, as the Properties view does
     * ({@link SchemaComparer#getChangedSequenceOptions}): the manager writes ALTER SEQUENCE with the clauses of the changed
     * options only (Oracle checks every clause against the current value, ORA-04007), and the current and start values are
     * no options, so nothing restarts the sequence. Where the manager can't (no editor, no such updatable property) the
     * increment, minimum and maximum get the standard clauses and the other options a note.
     * The type ({@link SchemaCompareItem.Property#TYPE}) goes through the manager where the driver lets it change; else
     * PostgreSQL gets {@code ALTER SEQUENCE … AS} ({@link #alterSequenceType}) and other databases a note: SQL Server can't
     * change it, and dropping and creating the sequence would restart its values, which this script never does.
     */
    private void alterSequence(@NotNull DBSSequence source, @NotNull DBSSequence target, @NotNull SchemaCompareItem item) throws DBException {
        DBECommandContext context = newContext();
        PropertySourceEditable properties = new PropertySourceEditable(context, target, target);
        Set<String> changed = new HashSet<>();
        Map<ObjectPropertyDescriptor, Object> options = properties.isEditable(target)
            ? SchemaComparer.getChangedSequenceOptions(monitor, source, target) : Map.of();
        for (SchemaCompareItem.Difference difference : item.getDifferences()) {
            if (difference.property() == SchemaCompareItem.Property.TYPE && difference.sourceValue() != null
                && options.keySet().stream().noneMatch(option -> SchemaComparer.SEQUENCE_TYPE_PROPERTIES.contains(option.getId()))) {
                alterSequenceType(source, target, difference, changed);
            }
        }
        if (properties.isEditable(target)) {
            for (Map.Entry<ObjectPropertyDescriptor, Object> option : options.entrySet()) {
                // The limits are already set with the type
                if (changed.add(option.getKey().getId())) {
                    properties.setPropertyValue(monitor, target, option.getKey(), option.getValue());
                }
            }
            render(context, new HashMap<>(), sequences);
        }
        StringBuilder clauses = new StringBuilder();
        for (SchemaCompareItem.Difference difference : item.getDifferences()) {
            if (difference.property() == SchemaCompareItem.Property.DEFINITION) {
                if (changed.stream().allMatch(id -> SchemaComparer.SEQUENCE_VALUE_PROPERTIES.containsValue(id)
                    || SchemaComparer.SEQUENCE_TYPE_PROPERTIES.contains(id))) {
                    sequences.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_sequence, getFullName(target))));
                }
                continue;
            }
            String keyword = switch (difference.property()) {
                case INCREMENT -> " INCREMENT BY "; //$NON-NLS-1$
                case MIN_VALUE -> " MINVALUE "; //$NON-NLS-1$
                case MAX_VALUE -> " MAXVALUE "; //$NON-NLS-1$
                default -> null;
            };
            if (keyword != null && difference.sourceValue() != null && !changed.contains(SchemaComparer.SEQUENCE_VALUE_PROPERTIES.get(difference.property()))) {
                clauses.append(keyword).append(difference.sourceValue());
            }
        }
        if (!clauses.isEmpty()) {
            sequences.add(new SQLDatabasePersistAction("Alter sequence " + source.getName(), //$NON-NLS-1$
                "ALTER SEQUENCE " + DBUtils.getObjectFullName(target, DBPEvaluationContext.DDL) + clauses)); //$NON-NLS-1$
        }
    }

    /**
     * The type of a sequence the driver's manager can't change. PostgreSQL changes it with {@code ALTER SEQUENCE … AS} and
     * keeps the current value; the source's limits go in the same statement (and are then {@code changed}): the server
     * keeps the target's limits unless they are the old type's own, and refuses limits the new type can't hold
     * ("MAXVALUE … is out of range for sequence data type smallint"). The type is read only from PostgreSQL 10 on, where
     * the statement exists. Other databases get a note: SQL Server can't change it, and DROP + CREATE would restart it.
     */
    private void alterSequenceType(
        @NotNull DBSSequence source,
        @NotNull DBSSequence target,
        @NotNull SchemaCompareItem.Difference type,
        @NotNull Set<String> changed
    ) {
        if (!DIALECT_ALTER_SEQUENCE_TYPE.equals(targetDataSource.getSQLDialect().getDialectId())) {
            sequences.add(comment(NLS.bind(SchemaCompareMessages.script_cannot_change_sequence_type, getFullName(target),
                type.sourceValue(), type.targetValue())));
            return;
        }
        StringBuilder sql = new StringBuilder("ALTER SEQUENCE ").append(DBUtils.getObjectFullName(target, DBPEvaluationContext.DDL)) //$NON-NLS-1$
            .append(" AS ").append(names.remap(Objects.requireNonNull(type.sourceValue()))); //$NON-NLS-1$
        if (source.getMinValue() != null) {
            sql.append(" MINVALUE ").append(source.getMinValue()); //$NON-NLS-1$
            changed.add(SchemaComparer.SEQUENCE_VALUE_PROPERTIES.get(SchemaCompareItem.Property.MIN_VALUE));
        }
        if (source.getMaxValue() != null) {
            sql.append(" MAXVALUE ").append(source.getMaxValue()); //$NON-NLS-1$
            changed.add(SchemaComparer.SEQUENCE_VALUE_PROPERTIES.get(SchemaCompareItem.Property.MAX_VALUE));
        }
        sequences.add(new SQLDatabasePersistAction("Alter sequence type " + source.getName(), sql.toString())); //$NON-NLS-1$
    }

    @NotNull
    private DBEPersistAction comment(@NotNull String text) {
        return createNote(targetDataSource, text);
    }

    @NotNull
    private static DBEPersistAction createNote(@Nullable DBPDataSource dataSource, @NotNull String text) {
        return new SQLDatabasePersistAction("Note", SQLUtils.generateCommentLine(dataSource, text).strip(), //$NON-NLS-1$
            DBEPersistAction.ActionType.COMMENT);
    }

    /**
     * Comment lines that start the script: what it does, and that nothing was run.
     */
    @NotNull
    public static List<DBEPersistAction> createHeader(@NotNull SchemaCompareResult result) {
        DBPDataSource dataSource = result.getTarget().getDataSource();
        List<DBEPersistAction> header = new ArrayList<>();
        for (String line : List.of(
            NLS.bind(SchemaCompareMessages.script_header_source, describe(result.getSource())),
            NLS.bind(SchemaCompareMessages.script_header_target, describe(result.getTarget())),
            SchemaCompareMessages.script_header_review)) {
            header.add(createNote(dataSource, line));
        }
        if (result.getLeftOut().policiesUnreadSource()) {
            header.add(createNote(dataSource, NLS.bind(SchemaCompareMessages.script_security_policies_unread, describe(result.getSource()))));
        }
        if (result.getLeftOut().policiesUnreadTarget()) {
            header.add(createNote(dataSource, NLS.bind(SchemaCompareMessages.script_security_policies_unread, describe(result.getTarget()))));
        }
        return header;
    }

    @NotNull
    private static String describe(@NotNull DBSObjectContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        String connection = dataSource == null ? "?" : dataSource.getContainer().getName(); //$NON-NLS-1$
        return connection + " / " + DBUtils.getObjectFullName(container, DBPEvaluationContext.UI); //$NON-NLS-1$
    }

}

