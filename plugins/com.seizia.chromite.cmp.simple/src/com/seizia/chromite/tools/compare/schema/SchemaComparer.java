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
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPInheritedObject;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBPObjectWithLazyDescription;
import com.seizia.chromite.model.DBPOverloadedObject;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPSystemObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCConnectException;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.preferences.DBPPropertySource;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLSecurityPolicies;
import com.seizia.chromite.model.struct.DBSAttributeCollation;
import com.seizia.chromite.model.struct.DBSAttributeGenerated;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstrainable;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.DBSTypedObjectEx;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSCheckConstraintContainer;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableCheckConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexOrdering;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.properties.DataSourcePropertyFilter;
import com.seizia.chromite.runtime.properties.ObjectAttributeDescriptor;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertyCollector;
import com.seizia.chromite.runtime.properties.PropertySourceEditable;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Compares the objects of two schemas (or databases), on the same or different connections.
 *
 * 설계:
 * <ul>
 *     <li>읽기: 컨테이너의 탐색기 노드를 먼저 새로 고치고(Object Explorer의 F5와 같음, 메타데이터 캐시를 비움) 그 아래 폴더를
 *     내려가며 객체를 모은다. 드라이버마다 시퀀스·루틴을 돌려주는 메서드가 달라도(공통 인터페이스 없음) 탐색기 구조는
 *     {@code plugin.xml}로 모든 드라이버에 있으므로 100개가 넘는 드라이버에 같은 코드가 돈다. 객체 종류는 모델 인터페이스로 나눈다
 *     ({@link DBSTable}, {@link DBSView}, {@link DBSProcedure}, {@link DBSSequence}). 시스템 객체와 숨은 객체는 뺀다.
 *     열이 만드는 시퀀스(드라이버의 시퀀스 속성 {@code identityOf}가 열을 가리킴: Oracle IDENTITY의 {@code ISEQ$$_n}, PostgreSQL
 *     identity·serial의 {@code <테이블>_<열>_seq})도 뺀다. 열 정의의 일부라 열을 만들면 따라 생기고, 따로 만들면 Oracle은 거부하고
 *     (ORA-32794) PostgreSQL은 둘째 시퀀스({@code …_seq1})를 만든다. 탐색기에서 시퀀스를 숨기지 않으려고 시스템 객체 표시 대신
 *     속성을 쓴다.
 *     테이블의 열·키·외래 키·인덱스·트리거는 모델 API로 읽는다({@link DBSEntity#getAttributes} 등, 테이블 디자이너와 같음).</li>
 *     <li>짝짓기: 이름이 같은 것, 남은 것 중 대소문자만 다른 것(다른 종류 DB: PostgreSQL {@code users} ↔ Oracle {@code USERS}).
 *     오버로드된 루틴은 인자 목록을 붙인 이름({@link DBPOverloadedObject})으로 짝짓는다. 원본 인자 형식의 스키마는 정의처럼 대상 이름으로
 *     바꾸고({@link #getMatchKey}), 남은 것은 따옴표를 빼고 다시 짝짓는다(PostgreSQL은 형식 이름에 따옴표를 붙이기도 안 붙이기도 한다).
 *     일반 모델의 루틴은 {@link DBPOverloadedObject}가 아니다(목록을 읽을 때 인자를 모른다). 그 메타 모델이 같은 이름의 루틴을 인자 형식으로
 *     가르는 서버면({@code supportsOverloadedProcedureNames}) 컨테이너마다 한 번 입력 인자 형식을 읽어({@code getProcedureArgumentTypes})
 *     이름 뒤에 붙인 것으로 짝짓는다({@link #readRoutineKeys}). 그렇지 않은 서버의 루틴은 전처럼 이름으로 짝짓고 인자를 읽지 않는다.
 *     외래 키는 이름보다 정의(열 → 참조 테이블(열))로,
 *     인덱스는 이름 다음에 정의(UNIQUE, 열)로 짝짓는다. 이름은 DB가 자동으로 붙이는 경우가 많기 때문이다(SQL Server {@code PK__…}).
 *     기본 키는 테이블에 하나라 이름을 보지 않고 열을 비교한다.</li>
 *     <li>키의 열은 모델이 방향을 알 때({@code DBSTableIndexOrdering}: SQL Server 키의 열은 그 인덱스의 열) 내림차순 열에 " DESC"를 붙여 비교하고,
 *     키가 서버의 인덱스인 DB({@link DBSTableConstraint#getKeyIndex}: SQL Server)는 그 인덱스의 클러스터형 여부를 형식(TYPE)으로 비교한다.
 *     테이블의 인덱스도 클러스터형 여부를 비교한다(뷰의 인덱스는 인덱스 종류 전체). 테이블 인덱스의 다른 종류(XML, 공간, columnstore)는
 *     스크립트가 원본에서 쓰는 인덱스 정의에 들어 있다.</li>
 *     <li>열 비교: 형식은 대상 DB의 형식으로 바꾼 원본 형식(데이터 옮기기와 같은 {@link DBStructUtils#mapTargetDataType})과 대상 형식을
 *     비교한다. 그래서 같은 종류 DB에서는 원본 형식 그대로, 다른 종류에서는 "원본 열로 대상에 만들 형식"과 비교된다.
 *     같은 종류 DB에서 스키마에 속한 사용자 정의 형식({@link #getSchemaTypeName})은 스키마까지 비교하고, 원본 형식의 스키마는 정의처럼
 *     대상 이름으로 바꾼다({@link SchemaNameMapper#remap}). SQL Server는 열의 별칭 형식을 스키마 없이({@code phone}) 내놓아
 *     {@code sales.phone}과 {@code dbo.phone}이 같다고 나왔고, PostgreSQL은 {@code s1} → {@code s2} 비교에서 각 스키마의 같은 도메인이
 *     다르다고 나왔다. 시스템 형식은 전처럼 글만 비교한다. NULL 허용, 기본값도
 *     비교한다. 기본값은 바깥 괄호(SQL Server {@code ((0))}), PostgreSQL 형 변환({@code ::text}), 공백을 걷어 비교하고, 다른 종류 DB에서는
 *     식별 열·자동 생성 열의 기본값을 비교하지 않는다(시퀀스 기본값과 IDENTITY는 같은 뜻이다).
 *     자동 생성(AUTO_INCREMENT, IDENTITY)도 비교한다. 같은 종류 DB에서는 드라이버의 속성 값(PostgreSQL identity의 Always/By Default)과,
 *     드라이버가 알려 주면 시작값·증가값(SQL Server {@code IDENTITY(seed, increment)}, {@link #AUTO_GENERATION_OPTION_PROPERTIES})으로,
 *     다른 종류 사이에서는 "DB가 값을 만드는가"만으로 비교한다. 대상이 쓰는 방법(IDENTITY, AUTO_INCREMENT, 시퀀스)이 DB마다 다르기 때문이다.</li>
 *     <li>UNIQUE 제약 조건은 외래 키처럼 정의(열 목록)로 먼저, 이름으로 다음에 짝짓는다. 이름 없이 만든 키는 DB가 이름을 붙인다.
 *     제약 조건 목록에 인덱스 객체를 그대로 넣는 드라이버의 고유 인덱스는 인덱스 비교에 맡긴다.</li>
 *     <li>정의 비교(뷰·루틴·트리거): 같은 종류 DB일 때만 한다. 원본 정의의 스키마 이름을 대상 이름으로 바꾸고({@link SchemaNameMapper})
 *     양쪽 글에서 대상 스키마·DB 한정자를 걷어 낸 뒤 공백을 하나로 모아 비교한다. 정의를 읽는 세션의 현재 DB에 따라 한정자가 붙기도
 *     빠지기도 하기 때문이다(MySQL {@code SHOW CREATE VIEW}). 다른 종류 DB 사이에서는 문법이 달라 비교하지 않고 "비교 안 함" 개수로 센다.
 *     PostgreSQL 같은 서버는 정의를 정규화해 돌려주므로 서버 버전이 다르면 같은 뷰도 다르게 보일 수 있다.</li>
 *     <li>뷰의 인덱스: 정의와 따로 만들고 지우는 인덱스를 알리는 뷰({@link DBSView#getViewIndexes}: SQL Server 인덱스된 뷰)는 정의가 같을 때
 *     그 인덱스를 테이블의 인덱스처럼 자식 항목(INDEX)으로 비교한다. 짝은 이름으로만 짓고(뷰의 인덱스 이름은 사용자가 붙이고 쿼리의 인덱스
 *     힌트가 이름을 쓴다), UNIQUE·열과 순서에 더해 인덱스 종류(클러스터형)도 비교한다. 정의가 다르면 스크립트가 뷰를 바꾸며 원본의 인덱스를
 *     모두 다시 쓰므로 인덱스를 자식으로 더하지 않는다(뷰 항목의 선택이 자식에서 정해져 정의 차이가 빠질 수 있다).</li>
 *     <li>시퀀스(같은 종류 DB): 증가값·최솟값·최댓값은 {@link DBSSequence}로 값과 함께, 그 밖의 옵션(캐시, 순환, 순서, Oracle
 *     {@code KEEP}·{@code SCALE}·{@code SESSION} 등)은 드라이버가 저장된 시퀀스에서 바꿀 수 있게 한 속성({@code updatable},
 *     {@link #getChangedSequenceOptions})으로 비교해 "정의 다름" 하나로 알린다(어느 절인지는 아래 DDL 비교가 보인다). 정의 글을 비교하지 않는
 *     이유: 글에는 현재 값이 들어가고(Oracle {@code START WITH <LAST_NUMBER>}) 스크립트는 바뀐 절만 다시 써야 하는데(Oracle ORA-04007)
 *     글에서 절을 골라내려면 DB마다 문법을 풀어야 한다. 속성은 드라이버 관리자가 Properties 화면과 같은 {@code ALTER SEQUENCE}로 쓴다.
 *     현재 값과 시작값({@link #SEQUENCE_POSITION_PROPERTIES})은 데이터이고 바꾸면 시퀀스가 다시 시작하므로 비교하지 않는다.
 *     값의 형식({@code AS <형식>}, {@link #SEQUENCE_TYPE_PROPERTIES})은 드라이버가 바꿀 수 없게 해도(PostgreSQL, SQL Server) 값과 함께 "형식 다름"으로
 *     알린다. 원본 형식의 스키마는 정의처럼 대상 이름으로 바꿔 비교한다(원본 스키마의 별칭 형식은 대상 스키마의 같은 이름 형식).</li>
 *     <li>설명(같은 종류 DB): 테이블·열·뷰·루틴과 모델에 설명이 있는 키·인덱스·트리거의 설명({@link #readDescription}: SQL Server
 *     {@code MS_Description}, PostgreSQL·Oracle {@code COMMENT}, MySQL {@code COMMENT})을 그 항목의 차이(DESCRIPTION)로 비교한다. 비어 있는
 *     설명은 없는 것이다. 정의 비교는 설명을 보지 않는다(정의는 주석 없이 읽는다). 드라이버의 설명 속성({@link #DESCRIPTION_PROPERTIES})을
 *     모니터로 읽는다: Oracle 주석과 MySQL 테이블 주석은 늦게 읽힌다. 설명이 정의 글에 들어 있는 객체(Oracle 트리거의 설명은 머리글,
 *     MySQL 루틴의 COMMENT 절)는 양쪽 설명이 모두 정의에 있으면 정의 비교에 맡긴다({@link #isInDefinition}). 시퀀스는 비교하지 않는다.
 *     다른 종류 DB 사이에서는 정의처럼 비교하지 않는다.</li>
 * </ul>
 * 모든 메서드는 작업 스레드에서 부른다(DB를 읽는다).
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-12-06 자동 생성(AUTO_INCREMENT, IDENTITY)과 UNIQUE 제약 조건을 비교하고, 정의·기본값 비교에서 대상 한정자를 걷어 냄.
 *   전에는 둘 다 비교하지 않아 스크립트로 만든 테이블에서 빠져도 같다고 나왔고, MySQL·MariaDB·Oracle 뷰는 스크립트를 돌린 뒤에도
 *   "정의 다름"으로 남았다 (docs/chromite/schema-compare.md "자동 생성과 UNIQUE", "정의 비교의 한정자")
 * - 2026-12-06 열이 만드는 시퀀스(identityOf)는 비교하지 않음. 전에는 따로 만드는 스크립트가 Oracle에서 멈추고(ORA-32794)
 *   PostgreSQL에서 {@code …_seq1}을 남겼다 (docs/chromite/schema-compare.md "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 * - 2026-12-11 같은 종류 DB에서 IDENTITY의 시작값·증가값도 비교함. 전에는 SQL Server {@code IDENTITY(5,2)}와 {@code IDENTITY(1,1)}이
 *   같다고 나왔다 (앱 변경 #281, docs/chromite/schema-compare.md "SQL Server IDENTITY 시작값·증가값")
 * - 2026-12-11 {@link #readDefinition}: 주석뿐인 글(드라이버가 읽을 수 없는 정의 자리에 두는 주석)은 정의가 아님. 전에는 SQL Server의
 *   암호화된 모듈이 글 "null"로 같다고 나오고 스크립트에 문장으로 들어갔다 (앱 변경 322, docs/chromite/schema-compare.md "읽을 수 없는 정의")
 * - 2026-12-20 같은 종류 DB에서 사용자 정의 형식을 스키마까지(원본 스키마는 대상 이름으로 바꿔) 비교함. 전에는 SQL Server의
 *   {@code sales.phone}과 {@code dbo.phone}이 같다고 나오고, 스키마를 옮기는 PostgreSQL 비교에서는 옮긴 스키마의 같은 도메인이
 *   다르다고 나왔다 (결함 548, docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 시퀀스의 증가값·최솟값·최댓값 밖의 옵션(드라이버가 바꿀 수 있는 속성)도 비교함. 전에는 캐시·순환·순서와 Oracle
 *   {@code KEEP}·{@code SCALE}·{@code SESSION}만 다른 시퀀스가 같다고 나와 스크립트가 그대로 두었다 (결함 559,
 *   docs/chromite/schema-compare.md "시퀀스 옵션")
 * - 2026-12-20 {@link #getDefinitionTypeNames}: 시퀀스의 형식과 루틴의 매개변수·반환 형식 중 스키마에 속한 것. 스크립트가 대상에 없는
 *   형식을 쓰는 시퀀스·루틴을 빼는 데 쓴다. 전에는 그 정의가 그대로 들어가 SQL Server에서 243·2715로 멈췄다 (결함 570,
 *   docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 루틴을 짝짓는 이름의 인자 형식에서 원본 스키마를 대상 이름으로 바꾸고({@link #getMatchKey}), 남은 것은 따옴표 없이 다시 짝지음.
 *   전에는 PostgreSQL {@code s1} → {@code s2} 스크립트가 만든 {@code f_a(s2.dom)}이 다시 비교해도 원본의 {@code f_a(s1.dom)}과 짝이 되지 않아
 *   "원본에만"·"대상에만"으로 남았다 (결함 570, docs/chromite/schema-compare.md "사용자 정의 형식")
 * - 2026-12-20 시퀀스의 형식({@code AS <형식>})을 비교함. 바꿀 수 있는 옵션만 비교해 형식만 다른 두 시퀀스가 같다고 나왔다
 *   (결함 573, docs/chromite/schema-compare.md "시퀀스 형식")
 * - 2026-12-20 {@link #readDefinition(DBRProgressMonitor, DBSObject, Map)}: DDL 옵션을 받는 읽기. 스크립트가 인덱스를 뒤에 쓰는 뷰를
 *   그 DDL 원본으로 만든다 (결함 599, docs/chromite/schema-compare.md "인덱스된 뷰")
 * - 2026-12-20 정의가 같은 뷰의 인덱스({@link DBSView#getViewIndexes})를 비교함. 전에는 인덱스만 다른 SQL Server 인덱스된 뷰가 같다고 나와
 *   스크립트에 들어가지 않았다 (작업 606, docs/chromite/schema-compare.md "뷰의 인덱스")
 * - 2026-12-20 같은 종류 DB에서 설명(주석)을 비교함({@link #compareDescription}). 전에는 설명만 다른 객체가 같다고 나와 스크립트가
 *   설명을 옮기지 않았다 (작업 607, docs/chromite/schema-compare.md "설명")
 * - 2026-12-20 키의 클러스터형 여부와 열 방향, 테이블 인덱스의 클러스터형 여부를 비교함({@link #getKeyColumns}, {@link #compareKeyClustering}).
 *   전에는 그것만 다른 키·인덱스가 같다고 나왔다 (결함 613, docs/chromite/schema-compare.md "키의 클러스터형")
 * - 2026-12-20 외래 키의 정의를 외래 키 자신의 참조 열로 비교함({@link #getReferencedColumnNames}). 전에는 드라이버가 알려 주는 참조 키의
 *   열을 썼다. MySQL·MariaDB의 외래 키는 키의 앞 열만 가리킬 수 있어 {@code c1(a) → p1(a)}가 {@code p1(a,b)}로 나오고, 같은 키의 다른 열을
 *   가리키는 두 외래 키가 같다고 나왔다 (결함 618, docs/chromite/schema-compare.md "외래 키의 참조 열")
 * - 2026-12-21 같은 이름의 루틴을 인자 형식으로 가르는 서버의 일반 모델 루틴을 이름과 입력 인자 형식으로 짝지음({@link #readRoutineKeys}).
 *   전에는 이름으로만 짝지어 일반 PostgreSQL에서 원본 {@code f_ov(integer)}가 대상 {@code f_ov()}와 짝이 되었고, 스크립트가 원본에도 있는
 *   대상의 오버로드를 지웠다 (결함 634, docs/chromite/model-fixes.md "일반 모델 루틴의 Schema Compare 짝짓기")
 * - 2026-12-26 대상이 키를 CREATE TABLE에서만 받으면(SQLite) DB가 키로 만든 인덱스를 그 키로 읽음({@link #getUniqueKeys}). 전에는 일반 인덱스로
 *   읽어 스크립트가 SQLite가 거절하는 {@code CREATE/DROP INDEX sqlite_autoindex_…}를 썼다 (결함 731, docs/chromite/schema-compare.md
 *   "ALTER TABLE이 없는 대상의 키")
 * - 2026-12-27 열의 정렬 규칙을 같은 종류 DB에서 비교함. MySQL·MariaDB의 문자 집합 차이도 이것으로 나온다. 전에는 같다고 나왔다
 *   (작업 881, docs/chromite/schema-compare.md "열의 문자 집합과 정렬 규칙")
 * - 2026-12-28 SQLite의 sqlite_sequence 행은 AUTOINCREMENT 열의 것이므로 시퀀스로 비교하지 않음: 스크립트가 SQLite에 없는 DROP SEQUENCE를 썼다
 *   (작업 960, docs/chromite/schema-compare.md "SQLite의 저장된 정의")
 * - 2026-12-28 두 SQLite 테이블의 CHECK, 옵션, 선언한 형식의 길이, 생성 식을 비교함({@link #compareStoredDefinitions}): 전에는
 *   같다고 나왔다 (작업 960, docs/chromite/schema-compare.md "SQLite에서 알리기만 하는 차이")
 * - 2026-12-28 SQLite 가상 테이블의 내부 테이블을 비교하지 않음: 대상에만 있는 것을 골라 지우면 남아 있는 가상 테이블이 깨졌다
 *   (작업 1031, docs/chromite/schema-compare.md "SQLite 가상 테이블의 내부 테이블")
 * - 2026-12-28 부분 인덱스의 조건을 비교하고({@link #getIndexCondition}), SQLite 인덱스의 식과 정렬 규칙도 비교함({@link #getIndexParts}):
 *   전에는 같다고 나왔다 (작업 1029, docs/chromite/schema-compare.md "인덱스의 조건")
 * - 2026-12-28 다른 종류의 DB와 비교할 때 생성 열을 자동 생성(identity)으로 보지 않음({@link #readComputedExpression}) (작업 1030, docs/chromite/schema-compare.md "생성 열과 다른 종류의 DB")
 * - 2026-12-28 DB가 키로 만든 인덱스({@link #isKeyIndex})를 대상이 무엇이든 그 키로 읽음: SQLite에서 다른 DB로 가는 스크립트가 sqlite_autoindex_…를
 *   따로 만들거나, 정의가 없다는 오류로 끝났다 (작업 1039, docs/chromite/schema-compare.md "SQLite가 키로 만든 인덱스")
 * - 2026-12-28 다른 종류의 DB와 비교할 때 기본 키 열을 NOT NULL로 봄({@link #isPrimaryKeyColumn}): SQLite는 INTEGER PRIMARY KEY를 NULL이라고 알려 줌
 *   (작업 1044, docs/chromite/schema-compare.md "SQLite의 NULL을 받는 키 열")
 * - 2026-12-28 다른 종류의 DB가 갖지 못하는 외래 키 규칙은 NO ACTION으로 봄({@link #getTargetRule}) (작업 1048,
 *   docs/chromite/schema-compare.md "대상에 없는 외래 키 규칙")
 * - 2026-12-28 인덱스의 포함 열을 키 열과 따로 비교함({@link #getIncludedColumns}). 키 열로 보여, 포함 열이 키 열이 된 유니크 인덱스가 같다고 나왔다
 *   (작업 1053, docs/chromite/schema-compare.md "인덱스의 포함 열")
 * - 2026-12-28 인덱스를 지웠다가 정의로 다시 만들 때 잃는 것과 열 변경을 막는 것을 드라이버에게 물음({@link #getRemakeObstacles},
 *   {@link #getAlterObstacles}) (작업 1040,
 *   docs/chromite/schema-compare.md "인덱스가 있는 열 바꾸기")
 * - 2026-12-28 컨테이너를 이름으로 다시 찾고({@link SchemaCompareSide}), 어느 한쪽에서 가려진 객체는 비교하지 않음({@link #isLeftOut}). 전에는
 *   원본에서 읽지 못한 객체가 "대상에만"으로 나와 스크립트가 대상의 것을 지웠다 (작업 1073, docs/chromite/schema-compare.md
 *   "읽지 못한 것과 없는 것")
 * - 2026-12-28 MySQL과 MariaDB가 같은 기본값을 다르게 적은 글을 같게 봄({@link #MYSQL_DEFAULT_PART}): 스크립트를 실행해도 차이가 남았다
 *   (작업 1138, docs/chromite/schema-compare.md "MySQL과 MariaDB의 기본값")
 * - 2026-12-28 MySQL과 MariaDB 열의 ON UPDATE CURRENT_TIMESTAMP를 비교함({@link #readOnUpdate}): 사라져도 같다고 나왔다 (작업 1140,
 *   docs/chromite/schema-compare.md "MySQL과 MariaDB의 ON UPDATE")
 * - 2026-12-29 기본값에서 따옴표 안의 글은 그대로 비교함({@link #normalizeDefault}): 'Y'와 'y'가 같다고 나왔다. 따옴표 안의 {@code ::}도 형 변환으로
 *   읽지 않음({@link #toLiteral}): 'a::b'가 다른 종류의 DB에 'a'로 갔다 (작업 1142, docs/chromite/schema-compare.md "기본값의 글자")
 * - 2026-12-29 다른 종류의 DB와 비교할 때 원본의 기본값 NULL을 기본값이 없는 것으로 읽음: 대상에만 있는 기본값이 나오지 않았다. MariaDB는 기본값이 없는
 *   열을 모두 NULL로 알린다 (작업 1144, docs/chromite/schema-compare.md "기본값 NULL")
 * - 2026-12-29 MySQL과 MariaDB 열의 INVISIBLE을 비교함({@link #isInvisible}): 사라져도 같다고 나왔다 (작업 1145,
 *   docs/chromite/schema-compare.md "MySQL과 MariaDB의 INVISIBLE 열")
 * - 2026-12-29 MariaDB의 JSON 열을 LONGTEXT가 아니라 JSON으로 비교함({@link #isMariaDBJson}): MySQL의 JSON과 끝없이 달랐다 (작업 1147,
 *   docs/chromite/schema-compare.md "MariaDB의 JSON 열")
 * - 2026-12-29 참조하는 테이블을 읽지 못한 외래 키를 다른 키로 보지 않음({@link SchemaCompareItem#isUnread}). 대상의 키를 지우는 문장이 나왔다 (작업 1146,
 *   docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2026-12-29 CHECK 제약 조건의 차이를 보임({@link #compareCheckConstraints}). 전에는 SQLite끼리만 비교하고 그 말이 없었다 (작업 1154,
 *   docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-29 MySQL의 고유 키를 다른 종류의 DB의 고유 인덱스와 견주고({@link #pairIndexKeys}), 대상 MySQL의 외래 키에 필요한 인덱스를 알리지
 *   않음({@link #getForeignKeyIndexNames}): 스크립트를 실행해도 끝없이 남았다 (작업 1041, docs/chromite/schema-compare.md
 *   "MySQL의 고유 키와 다른 종류의 고유 인덱스")
 * - 2026-12-29 H2가 제약으로 만든 인덱스를 인덱스로 보지 않음({@link #getConstraintIndexNames}): 끝까지 "대상에만 있음"으로 남았다 (작업 1097,
 *   docs/chromite/schema-compare.md "H2가 제약 조건으로 만든 인덱스")
 * - 2026-12-29 한쪽이 읽지 못한 열·키·인덱스를 없는 것으로 보지 않음({@link #holdUnread}). 대상의 것을 지우는 문장이 나왔다 (작업 1083,
 *   docs/chromite/unread-table-parts.md)
 * - 2026-12-29 매개변수 형식을 읽지 못한 루틴과 이름이 같은 루틴을 지우거나 만들지 않음({@link #holdUnreadRoutines}) (작업 1187,
 *   docs/chromite/postgresql-unlisted-types.md)
 * - 2026-12-29 속성이나 키의 열을 읽다 난 오류를 올림({@link #readProperty}, {@link #getKeySignature}): 로그에만 남아 값이 없는 것이나 다른 키로 보였다
 *   (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 서버가 읽기를 거절한 객체는 그것만 보류하고 비교를 계속함({@link #checkRefused}): 읽을 수 없는 객체 하나가 모든 비교를 막지 않게 한다
 *   (작업 1083, 같은 문서)
 * - 2026-12-29 서버가 다른 이름으로 저장하는 형식을 같게 봄({@link StoredTypeNames}). 스크립트를 실행한 뒤에도 같은 차이가 다시 나왔다 (작업 1134,
 *   docs/chromite/schema-compare.md "서버가 바꿔 저장하는 형식 이름")
 * - 2026-12-29 소수 형식의 식별 열과 그것을 참조하는 열은 MySQL과 MariaDB에서 BIGINT가 됨({@link #mapType}). 서버가 소수 형식의 AUTO_INCREMENT를
 *   거절했다 (작업 1210, docs/chromite/schema-compare.md "소수 형식의 식별 열")
 * - 2026-12-29 PostgreSQL 대상과, 자릿수 없는 소수 형식의 SQL Server·MySQL 대상에서도 BIGINT가 됨({@link DBStructUtils#getNumberingType}). 자동 증가가 빠지거나
 *   테이블이 만들어지지 않았다 (작업 1058, 같은 문서의 같은 곳)
 * - 2026-12-29 SQL Server 열의 SPARSE, COLUMN_SET, MASKED, ROWGUIDCOL({@link #readAttributes})과 XML 스키마 컬렉션({@link #getXmlType})을 비교함:
 *   달라도 같다고 나왔다 (작업 1076, docs/chromite/schema-compare.md "SQL Server 열의 성질")
 * - 2026-12-29 정의가 다른 뷰의 설명을 읽지 못하면 뷰를 보류함({@link #checkLazyDescriptions}): Oracle 뷰의 정의에는 설명이 들어 있어, 읽지 못한 설명
 *   때문에 뷰를 다시 만들었다 (작업 1211, docs/chromite/unread-table-parts.md "설명을 읽지 못하면")
 * - 2026-12-29 SQL Server 시스템 버전 관리 테이블의 기간 열과 시스템 버전 관리를 비교함. 이력 테이블은 테이블과 함께 만들어지므로 따로 나오지 않음
 *   ({@link #withoutHistoryTables}). 보통 테이블이 되고도 같다고 나왔다 (작업 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
 * - 2026-12-29 정밀도 없는 Oracle NUMBER의 식별 열과 그 열로 이어지는 외래 키의 열도 MySQL과 MariaDB에서 BIGINT({@link #mapType}). 두 서버는 소수
 *   형식의 AUTO_INCREMENT를 거절한다 (작업 914, docs/chromite/schema-compare.md "소수 형식의 식별 열")
 * - 2026-12-29 SQL Server 인덱스, 키, 테이블의 옵션을 비교함({@link #compareOptions}). 압축이나 IGNORE_DUP_KEY가 달라도 같다고 나왔다
 *   (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2026-12-29 생성 열의 식과 종류를 모든 드라이버에서 {@link DBSAttributeGenerated}로 읽어 같은 제품끼리 비교함. 전에는 SQLite만 비교했다 (작업 853,
 *   docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-29 다른 종류의 DB에서 이름이 바뀐 인덱스를 다시 찾음({@link SchemaIndexNames}) (작업 1059,
 *   docs/chromite/schema-compare.md "다른 종류의 DB의 인덱스 이름")
 * - 2026-12-29 SQL Server의 메모리 최적화 테이블인지를 비교하고 그 열·키·인덱스를 지우지 않음({@link #compareMemory}). 다르다는 말 없이 키를 지웠다가
 *   만드는 문장이 비교할 때마다 나왔다 (작업 1270, docs/chromite/schema-compare.md "메모리 최적화 테이블")
 * - 2026-12-29 같은 종류의 DB(PostgreSQL, MySQL, MariaDB, Oracle, H2)의 CHECK를 테이블 아래의 항목으로 비교함({@link #compareCheckItems}): 스크립트가
 *   주석만 써서 직접 옮겨야 했다 (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-29 SQL Server의 CHECK도 비교함. 스키마마다 질의 하나로 읽고({@link #readConstraints}), 식을 볼 수 없는 것({@link Check#isUnread})은
 *   차이로 보지 않음 (작업 1154, 같은 문서의 "SQL Server의 CHECK")
 * - 2026-12-29 로그인이 정의를 볼 수 없는 SQL Server 테이블의 CHECK는 비교하지 않고 읽지 못했다고 함({@link #isChecksHidden}): 한쪽에 없는 것으로
 *   보여 대상의 것을 지우는 문장이 나올 수 있었다 (작업 1154, 같은 절)
 * - 2026-12-29 H2가 지은 이름의 인덱스는 이름보다 열로 먼저 짝을 지음({@link #isMadeName}) (작업 1300, docs/chromite/schema-compare.md
 *   "H2가 지은 이름")
 * - 2026-12-30 CHECK를 읽지 않는 드라이버를 결과에 알림({@link #addProductsWithoutChecks}): 비교하지 않았는데 같다고 보였다 (작업 1291,
 *   docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-30 정의에서 문자열과 이름 안의 공백, 줄 주석의 끝을 무시하지 않음({@link DefinitionText}): 하는 일이 다른 정의가 같다고 나왔다 (작업 1345,
 *   docs/chromite/schema-compare.md "정의의 공백")
 * - 2026-12-30 형식의 따옴표 안에서는 공백과 대소문자를 봄({@link #normalizeType}): ENUM의 다른 값 목록이 같다고 나왔다 (작업 1349,
 *   docs/chromite/schema-compare.md "ENUM과 SET의 값")
 * - 2026-12-30 SQL Server가 로그인에게 보여 주지 않는 기본값과 계산 열의 식을 없는 것으로 보지 않음({@link #getHiddenDefinition}): 대상의 기본값을 지우는
 *   문장이 나왔다 (작업 1368, docs/chromite/schema-compare.md "SQL Server의 숨은 기본값과 식")
 * - 2027-01-02 드라이버 속성의 목록을 클래스마다 한 번만 읽음({@link #CLASS_PROPERTIES}): 열마다 다시 읽는 것이 비교 시간의 대부분이었다 (작업 1037,
 *   docs/chromite/schema-compare.md "드라이버 속성 읽기")
 * - 2027-01-02 Oracle의 DEFAULT ON NULL을 기본값의 차이로 봄({@link #readDefaultOnNull}) (작업 1385, docs/chromite/schema-compare.md
 *   "Oracle의 DEFAULT ON NULL")
 * - 2027-01-02 테이블의 행 보안과 정책을 비교함({@link #compareRowSecurity}) (작업 1399, 같은 문서 "PostgreSQL의 행 보안")
 * - 2027-01-02 SQL Server와 Oracle의 보안 정책을 비교함({@link #compareSecurityPolicies}) (작업 1400, 같은 문서
 *   "SQL Server와 Oracle의 보안 정책")
 * - 2027-01-02 Oracle 대상에서 기본 키 때문에만 NOT NULL인 열은 NULL 허용의 차이로 보지 않음({@link #isNullabilityOfKey}) (작업 1441, 같은 문서
 *   "Oracle의 기본 키와 NOT NULL")
 */
public final class SchemaComparer {

    private static final Log log = Log.getLog(SchemaComparer.class);

    /**
     * The driver properties of a class, in their order. Finding them walks all methods of the class and looks up every name in the
     * language files: too slow for each column. They say nothing of an object, so all comparers share them.
     */
    private static final ClassValue<List<ObjectPropertyDescriptor>> CLASS_PROPERTIES = new ClassValue<>() {
        @Override
        protected List<ObjectPropertyDescriptor> computeValue(@NotNull Class<?> type) {
            return List.copyOf(ObjectAttributeDescriptor.extractAnnotations(null, type, null, null));
        }
    };

    /**
     * Folder levels walked below the container (SQL Server: database &gt; Programmability &gt; Stored Procedures).
     */
    private static final int MAX_FOLDER_DEPTH = 3;
    // As normalizeType gives it
    private static final Pattern WHOLE_DECIMAL = Pattern.compile("numeric\\((\\d+)(?:,0)?\\)"); //$NON-NLS-1$
    // Every number of so many digits is a BIGINT
    private static final int BIGINT_DIGITS = 18;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+"); //$NON-NLS-1$
    /**
     * PostgreSQL casts in defaults ({@code 'a'::character varying}, {@code '{}'::integer[]}).
     */
    private static final Pattern CAST = Pattern.compile("::\"?[A-Za-z_][\\w ]*\"?(\\([^)]*\\))?(\\[])*"); //$NON-NLS-1$
    /**
     * The parts of a default that MySQL and MariaDB write each in its own way: the character set of a text (MySQL
     * {@code _utf8mb4'a'}), bytes (MySQL {@code 0x4E}, MariaDB {@code x'4e'}) and the present time (MySQL
     * {@code CURRENT_TIMESTAMP} alone and {@code now()} in an expression, MariaDB {@code current_timestamp()}). A quoted text
     * is matched whole, so that nothing in it counts.
     */
    private static final Pattern MYSQL_DEFAULT_PART = Pattern.compile(
        "\\b_utf8mb4(?=')|\\bx'(?<bytes>[0-9a-f]*)'|\\b(?:now(?=\\()|current_timestamp\\b)(?:\\((?<digits>\\d*)\\))?|'[^'\\\\]*+(?:(?:\\\\.|'')[^'\\\\]*+)*+'", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ESCAPED = Pattern.compile("\\\\.", Pattern.DOTALL); //$NON-NLS-1$
    /**
     * What is in quotes in a default, a text or a name. The quoted name of a type stays for {@link #CAST}.
     */
    private static final Pattern QUOTED = Pattern.compile("'[^']*+(?:''[^']*+)*+'|(?<!::)\"[^\"]*+(?:\"\"[^\"]*+)*+\""); //$NON-NLS-1$
    /**
     * What is in quotes in a type: a value of ENUM or SET, or a quoted name. MySQL, MariaDB and ClickHouse write a backslash in a
     * value as an escape. In brackets a number or nothing is an array's length.
     */
    private static final Pattern TYPE_QUOTED = Pattern.compile("'[^'\\\\]*+(?:(?:\\\\.|'')[^'\\\\]*+)*+'" //$NON-NLS-1$
        + "|\"[^\"]*+(?:\"\"[^\"]*+)*+\"|`[^`]*+(?:``[^`]*+)*+`|\\[(?!\\s*\\d*\\s*])[^\\]]*+]", Pattern.DOTALL); //$NON-NLS-1$
    private static final Pattern QUOTED_PLACE = Pattern.compile("\0(\\d+)\0"); //$NON-NLS-1$
    private static final Pattern LITERAL = Pattern.compile("-?\\d+(\\.\\d+)?|'([^']|'')*'"); //$NON-NLS-1$
    /**
     * Column properties of the drivers that say a column's auto-generation, the specific one first: SQL Server and
     * PostgreSQL {@code identity} (their isAutoGenerated also covers computed columns and sequence defaults), MySQL and
     * others {@code autoGenerated}.
     */
    static final List<String> AUTO_GENERATION_PROPERTIES = List.of("identity", "autoGenerated"); //$NON-NLS-1$ //$NON-NLS-2$
    /**
     * Column properties of the drivers that say the first value and the step of an identity's values (SQL Server
     * {@code IDENTITY(seed, increment)}), compared and copied with the auto-generation in the same database type.
     */
    static final List<String> AUTO_GENERATION_OPTION_PROPERTIES = List.of("seedValue", "incrementValue"); //$NON-NLS-1$ //$NON-NLS-2$
    /**
     * The column property of the MySQL driver with the attributes that have no property of their own, and the ON UPDATE clause
     * in it. MySQL writes {@code CURRENT_TIMESTAMP}, MariaDB {@code current_timestamp()}, both the digits of the column's type.
     */
    static final String PROP_EXTRA_INFO = "extraInfo"; //$NON-NLS-1$
    // What H2 calls a constraint or an index without a name: digits of the table name's hash, then a number
    private static final Pattern H2_MADE_NAME = Pattern.compile("(?:CONSTRAINT|INDEX)_[0-9A-F]{1,8}(?:_\\d+)?"); //$NON-NLS-1$
    // The names in a CHECK of MariaDB, and a word that is no function, which is a name only in a text without quotes
    private static final Pattern NAME_IN_CHECK = Pattern.compile("`((?:[^`]|``)+)`|\"((?:[^\"]|\"\")+)\"|\\b(\\w+)\\b(?!\\s*\\()"); //$NON-NLS-1$
    private static final Pattern TEXT_IN_CHECK = Pattern.compile("'[^'\\\\]*+(?:(?:\\\\.|'')[^'\\\\]*+)*+'", Pattern.DOTALL); //$NON-NLS-1$
    // What PostgreSQL writes after the condition of a CHECK
    private static final Pattern POSTGRESQL_CHECK = Pattern.compile("(\\(.*\\))((?: (?:NO INHERIT|NOT VALID|NOT ENFORCED))+)", Pattern.DOTALL); //$NON-NLS-1$
    private static final Pattern STANDARD_TEXT = Pattern.compile("'[^']*+(?:''[^']*+)*+'"); //$NON-NLS-1$
    private static final Pattern TEXT_LIST_ITEM = Pattern.compile("\\((E?'[^']*+(?:''[^']*+)*+'::character varying)\\)::text(?!\\[)"); //$NON-NLS-1$
    // What Oracle makes of NOT NULL
    private static final Pattern NOT_NULL_CHECK = Pattern.compile("\"[^\"]+\" IS NOT NULL"); //$NON-NLS-1$
    // What MariaDB makes of the type JSON
    private static final Pattern JSON_CHECK = Pattern.compile("json_valid\\((?:`(?:[^`]|``)+`|\"(?:[^\"]|\"\")+\"|\\w+)\\)"); //$NON-NLS-1$
    private static final String JSON_BASE_TYPE = "longtext"; //$NON-NLS-1$
    private static final String JSON_COLLATION = "utf8mb4_bin"; //$NON-NLS-1$
    static final String TYPE_JSON = "json"; //$NON-NLS-1$
    static final Pattern INVISIBLE = Pattern.compile("\\s*,?\\s*\\bINVISIBLE\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    static final Pattern ON_UPDATE = Pattern.compile("\\bon update current_timestamp(?:\\((\\d*)\\))?", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    /**
     * The expression of a computed column of Firebird, whose driver has no {@link DBSAttributeGenerated}.
     */
    private static final String PROP_COMPUTED_DEFINITION = "computedDefinition"; //$NON-NLS-1$
    /**
     * Index properties of the drivers: the condition of a partial index (PostgreSQL, SQL Server, SQLite), and the columns and
     * expressions of an index whose columns the model does not have all, with a list that says which are expressions (SQLite).
     */
    private static final String PROP_INDEX_CONDITION = "predicateExpression"; //$NON-NLS-1$
    private static final String PROP_INDEX_PARTS = "keyParts"; //$NON-NLS-1$
    private static final String PROP_INDEX_EXPRESSIONS = "keyExpressions"; //$NON-NLS-1$
    private static final String PROP_INDEX_COLUMN_INCLUDED = "included"; //$NON-NLS-1$
    private static final String PROP_INDEX_REMAKE_OBSTACLES = "remakeObstacles"; //$NON-NLS-1$
    // The options of a SQL Server index or key, those that ALTER INDEX … SET takes, and those of a table without a clustered index
    static final String PROP_INDEX_OPTIONS = "indexOptions"; //$NON-NLS-1$
    static final String PROP_INDEX_SETTABLE_OPTIONS = "settableOptions"; //$NON-NLS-1$
    static final String PROP_HEAP_OPTIONS = "heapOptions"; //$NON-NLS-1$
    private static final String PROP_COLUMN_ALTER_OBSTACLES = "alterObstacles"; //$NON-NLS-1$
    /**
     * What a SQL Server column is besides its type. The schema collection of an xml column belongs to the type.
     */
    static final String PROP_SPARSE = "sparse"; //$NON-NLS-1$
    static final String PROP_COLUMN_SET = "columnSet"; //$NON-NLS-1$
    static final String PROP_ROW_GUID_COL = "rowGuidCol"; //$NON-NLS-1$
    /** Oracle: what stands between DEFAULT and the value, {@code ON NULL} (see readDefaultOnNull) */
    static final String PROP_DEFAULT_ON_NULL = "defaultOnNull"; //$NON-NLS-1$
    static final String PROP_MASKING_FUNCTION = "maskingFunction"; //$NON-NLS-1$
    // The ENCRYPTED clause of a SQL Server column
    static final String PROP_ENCRYPTION = "encryption"; //$NON-NLS-1$
    static final String PROP_MISSING_ENCRYPTION_KEY = "missingEncryptionKey"; //$NON-NLS-1$
    static final String PROP_FILESTREAM = "filestream"; //$NON-NLS-1$
    static final String PROP_XML_SCHEMA = "xmlSchema"; //$NON-NLS-1$
    static final String PROP_MISSING_XML_SCHEMA = "missingXmlSchema"; //$NON-NLS-1$
    /**
     * What a period column of a SQL Server temporal table has in its declaration, and of the table: what its history is, by the
     * {@code VERSIONING_*} keys, and whether it is the history of another.
     */
    static final String PROP_PERIOD_CLAUSE = "periodClause"; //$NON-NLS-1$
    private static final String PROP_SYSTEM_VERSIONING = "systemVersioningOptions"; //$NON-NLS-1$
    private static final String PROP_HISTORY_TABLE = "historyTable"; //$NON-NLS-1$
    // DURABILITY of a memory-optimized SQL Server table, null for a table on disk
    private static final String PROP_MEMORY_DURABILITY = "memoryDurability"; //$NON-NLS-1$
    static final String DURABILITY_SCHEMA_ONLY = "SCHEMA_ONLY"; //$NON-NLS-1$
    private static final String CLAUSE_MEMORY_OPTIMIZED = "MEMORY_OPTIMIZED = ON"; //$NON-NLS-1$
    static final String VERSIONING_SCHEMA = "schema"; //$NON-NLS-1$
    static final String VERSIONING_TABLE = "table"; //$NON-NLS-1$
    static final String VERSIONING_SYSTEM_NAMED = "systemNamed"; //$NON-NLS-1$
    static final String VERSIONING_RETENTION = "retention"; //$NON-NLS-1$
    static final String CLAUSE_FILESTREAM = "FILESTREAM"; //$NON-NLS-1$
    static final String CLAUSE_SPARSE = "SPARSE"; //$NON-NLS-1$
    static final String CLAUSE_COLUMN_SET = "COLUMN_SET"; //$NON-NLS-1$
    static final String CLAUSE_ROW_GUID_COL = "ROWGUIDCOL"; //$NON-NLS-1$
    static final String CLAUSE_SYSTEM_VERSIONING = "SYSTEM_VERSIONING"; //$NON-NLS-1$
    /**
     * Hidden table property of the drivers that says a table is an internal one of another table (SQLite, Oracle).
     */
    private static final String PROP_SHADOW_TABLE = "shadowTable"; //$NON-NLS-1$
    /**
     * Hidden properties of the drivers that read a definition the server only gives as a text (SQLite). A driver without them
     * has none of these differences.
     */
    private static final String PROP_TABLE_OPTIONS = "tableOptions"; //$NON-NLS-1$
    private static final String PROP_CHECK_CLAUSE = "checkClause"; //$NON-NLS-1$
    /**
     * The condition of a CHECK constraint: MySQL and MariaDB, PostgreSQL, Oracle. The other drivers have
     * {@link DBSTableCheckConstraint}.
     */
    private static final List<String> CHECK_CONDITION_PROPERTIES = List.of(PROP_CHECK_CLAUSE, "source", "searchCondition"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final String PROP_CHECK_CONDITIONS = "checkConditions"; //$NON-NLS-1$
    /**
     * Hidden property of the drivers: what follows the condition of a CHECK constraint in its declaration, empty for nothing and
     * null when it can't be read or an ALTER TABLE can't make such a constraint. A driver without it has only the condition.
     */
    private static final String PROP_CHECK_STATE = "checkState"; //$NON-NLS-1$
    // In the state of a CHECK of Oracle that is not enforced
    private static final String CHECK_DISABLED = "DISABLE"; //$NON-NLS-1$
    // Whether a CHECK of MariaDB is in the definition of a column
    private static final String PROP_CHECK_IN_COLUMN = "inColumn"; //$NON-NLS-1$
    /**
     * The databases whose CHECK constraints are items of their own, which the script makes, changes and drops: on each of them it
     * was measured that a constraint made from the server's text reads back as the same text.
     *
     * @see #isCheckScripted
     */
    private static final Set<String> DIALECTS_OF_SCRIPTED_CHECKS = Set.of(SchemaScriptGenerator.DIALECT_POSTGRESQL,
        SchemaScriptGenerator.DIALECT_MYSQL, SchemaScriptGenerator.DIALECT_ORACLE, SchemaScriptGenerator.DIALECT_H2,
        SchemaScriptGenerator.DIALECT_SQLSERVER);
    /**
     * Hidden property of the SQL Server driver's tables: their CHECK constraints, read with one query for the whole schema.
     */
    private static final String PROP_SCHEMA_CHECKS = "schemaCheckConstraints"; //$NON-NLS-1$
    // Whether the login may not see all CHECK constraints of a SQL Server table
    private static final String PROP_CHECKS_HIDDEN = "checkConstraintsHidden"; //$NON-NLS-1$
    // The clause of a SQL Server column whose definition the login may not see
    private static final String PROP_HIDDEN_DEFINITION = "hiddenDefinition"; //$NON-NLS-1$
    static final String CLAUSE_COMPUTED = "AS"; //$NON-NLS-1$
    // The states of a SQL Server CHECK: the first is one that is off, the second one whose table can have rows it never checked
    static final String CHECK_STATE_NOCHECK = "NOCHECK CONSTRAINT"; //$NON-NLS-1$
    static final String CHECK_STATE_WITH_NOCHECK = "WITH NOCHECK"; //$NON-NLS-1$
    static final String CHECK_STATE_NOT_FOR_REPLICATION = "NOT FOR REPLICATION"; //$NON-NLS-1$
    // A name with a qualifier in a SQL Server definition, where the server puts every name in brackets
    private static final Pattern QUALIFIED_NAME = Pattern.compile("\\[((?:[^]]|]])+)]\\s*\\.\\s*\\["); //$NON-NLS-1$
    private static final String PROP_DECLARED_TYPE = "declaredType"; //$NON-NLS-1$
    /**
     * Sequence property of the drivers that names the column whose definition makes the sequence (Oracle, PostgreSQL).
     */
    private static final List<String> SEQUENCE_COLUMN_PROPERTIES = List.of("identityOf"); //$NON-NLS-1$
    /**
     * Sequence property of the drivers that says the sequence's type as its definition names it ({@code AS <type>}: SQL
     * Server, PostgreSQL). Compared as a type difference of its own, not as one of the options.
     */
    static final List<String> SEQUENCE_TYPE_PROPERTIES = List.of("dataType"); //$NON-NLS-1$
    /**
     * Sequence properties of the drivers that say where the sequence's values are, not how it makes them: the current
     * value (Oracle {@code LAST_NUMBER}, which its DDL writes as {@code START WITH}; PostgreSQL {@code last_value}) and the
     * start value (SQL Server, PostgreSQL, MariaDB). They are data, and setting them restarts the sequence (PostgreSQL
     * {@code RESTART}, SQL Server {@code RESTART WITH}), so they are neither compared nor copied.
     */
    private static final Set<String> SEQUENCE_POSITION_PROPERTIES = Set.of("lastValue", "startValue"); //$NON-NLS-1$ //$NON-NLS-2$
    /**
     * The driver property of each sequence value compared through {@link DBSSequence} with a label of its own.
     */
    static final Map<SchemaCompareItem.Property, String> SEQUENCE_VALUE_PROPERTIES = Map.of(
        SchemaCompareItem.Property.INCREMENT, "incrementBy", //$NON-NLS-1$
        SchemaCompareItem.Property.MIN_VALUE, "minValue", //$NON-NLS-1$
        SchemaCompareItem.Property.MAX_VALUE, "maxValue"); //$NON-NLS-1$
    /**
     * Properties of the drivers that hold an object's description, the common one first: {@code description} (SQL Server
     * MS_Description, PostgreSQL and MySQL comments), Oracle {@code comment} (its table and column comments are read
     * lazily, and its managers write COMMENT ON for that property).
     */
    static final List<String> DESCRIPTION_PROPERTIES = List.of(DBConstants.PROP_ID_DESCRIPTION, "comment"); //$NON-NLS-1$

    private record Pair<T>(@Nullable T source, @Nullable T target) {
    }

    /**
     * The expression of a generated column and whether its values are stored.
     */
    private record Generation(@NotNull String expression, boolean stored) {

        @NotNull
        String getText(@NotNull DBSObject column) {
            boolean wrapped = expression.startsWith("(") && isWrapped(expression); //$NON-NLS-1$
            boolean sqlServer = SchemaScriptGenerator.DIALECT_SQLSERVER.equals(column.getDataSource().getSQLDialect().getDialectId());
            return (wrapped ? expression : "(" + expression + ")") + (!stored ? "" : sqlServer ? " PERSISTED" : " STORED"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        }
    }

    private final DBRProgressMonitor monitor;
    private final SchemaCompareSide sourceSide;
    private final SchemaCompareSide targetSide;
    private final DBSObjectContainer source;
    private final DBSObjectContainer target;
    private final boolean sameDialect;
    private final SchemaNameMapper nameMapper;
    /**
     * The names of new indexes, null where the source's names can stay.
     */
    @Nullable
    private SchemaIndexNames indexNames;
    private final Map<DBSEntity, DBSEntity> tablePairs = new IdentityHashMap<>();
    /**
     * Routines of a generic model whose server tells the routines of one name apart by their argument types, with their
     * keys: name and input argument types ({@link #readRoutineKeys}).
     */
    private final Map<DBSObject, String> routineKeys = new IdentityHashMap<>();
    /**
     * Tables that aren't compared and have no known counterpart ({@link #isLeftOut}).
     */
    private final Set<DBSEntity> filteredTables = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean filteredBySource;
    private boolean filteredByTarget;
    private int filtered;
    private final Set<String> productsWithoutChecks = new LinkedHashSet<>();
    private SQLSecurityPolicies sourcePolicies = SQLSecurityPolicies.NONE;
    private SQLSecurityPolicies targetPolicies = SQLSecurityPolicies.NONE;
    private int identical;
    private int notCompared;

    private SchemaComparer(@NotNull DBRProgressMonitor monitor, @NotNull SchemaCompareSide sourceSide, @NotNull SchemaCompareSide targetSide) {
        this.monitor = monitor;
        this.sourceSide = sourceSide;
        this.targetSide = targetSide;
        this.source = sourceSide.getContainer();
        this.target = targetSide.getContainer();
        DBPDataSource sourceDataSource = source.getDataSource();
        DBPDataSource targetDataSource = target.getDataSource();
        this.sameDialect = sourceDataSource != null && targetDataSource != null && sourceDataSource.getClass() == targetDataSource.getClass();
        this.nameMapper = new SchemaNameMapper(source, target, sameDialect);
    }

    /**
     * Finds both containers by their names, reads them again from the database and compares them.
     *
     * @throws DBException also when a container isn't found or can't be read: its objects are never taken as missing
     */
    @NotNull
    public static SchemaCompareResult compare(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer source,
        @NotNull DBSObjectContainer target
    ) throws DBException {
        List<SchemaCompareSide> sides = SchemaCompareSide.open(monitor, List.of(source, target));
        try {
            return new SchemaComparer(monitor, sides.get(0), sides.get(1)).run();
        } finally {
            sides.forEach(SchemaCompareSide::close);
        }
    }

    @NotNull
    private SchemaCompareResult run() throws DBException {
        monitor.beginTask("Compare schemas", 3);
        monitor.subTask("Read " + source.getName());
        Map<SchemaCompareItem.Kind, List<DBSObject>> sourceObjects = readObjects(sourceSide);
        sourceSide.checkExists(monitor);
        monitor.worked(1);
        monitor.subTask("Read " + target.getName());
        Map<SchemaCompareItem.Kind, List<DBSObject>> targetObjects = readObjects(targetSide);
        readRoutineKeys(sourceObjects.get(SchemaCompareItem.Kind.ROUTINE));
        readRoutineKeys(targetObjects.get(SchemaCompareItem.Kind.ROUTINE));
        if (!sameDialect && SchemaIndexNames.isUniqueInSchema(target)) {
            indexNames = new SchemaIndexNames(monitor, target, sourceObjects.get(SchemaCompareItem.Kind.TABLE), getRelations(sourceObjects),
                targetObjects.get(SchemaCompareItem.Kind.TABLE), getRelations(targetObjects));
        }
        sourcePolicies = readSecurityPolicies(source);
        if (sameDialect) {
            targetPolicies = readSecurityPolicies(target);
        }
        monitor.worked(1);

        List<SchemaCompareItem> items = new ArrayList<>();
        boolean onlyTables = sourceSide.isOnlyTables() || targetSide.isOnlyTables();
        for (SchemaCompareItem.Kind kind : onlyTables ? List.of(SchemaCompareItem.Kind.TABLE, SchemaCompareItem.Kind.VIEW)
            : List.of(SchemaCompareItem.Kind.TABLE, SchemaCompareItem.Kind.VIEW, SchemaCompareItem.Kind.ROUTINE, SchemaCompareItem.Kind.SEQUENCE)) {
            Set<DBSObject> sources = Collections.newSetFromMap(new IdentityHashMap<>());
            sources.addAll(sourceObjects.get(kind));
            Function<DBSObject, String> key = o -> getMatchKey(o, sources.contains(o));
            List<Pair<DBSObject>> pairs = match(sourceObjects.get(kind), targetObjects.get(kind),
                List.of(key, o -> key.apply(o).toLowerCase(Locale.ROOT), o -> stripQuotes(key.apply(o).toLowerCase(Locale.ROOT))));
            if (kind == SchemaCompareItem.Kind.TABLE) {
                pairs = withoutHistoryTables(pairs);
                // Before the tables are compared: a foreign key can refer to any of them
                pairs.stream().filter(pair -> isLeftOut(kind, pair)).forEach(this::addFilteredTable);
                // Also before that: a key or an index can bring a new column into the list of its table or of the referenced one
                for (Pair<DBSObject> pair : pairs) {
                    SchemaCompareSide.checkCanceled(monitor);
                    if (pair.source() != null && pair.target() != null && !isLeftOut(kind, pair)) {
                        try {
                            readUnreadParts(monitor, (DBSEntity) pair.source());
                            readUnreadParts(monitor, (DBSEntity) pair.target());
                        } catch (DBException e) {
                            // The comparison of the table reads them again and holds it
                            checkRefused(e);
                        }
                    }
                }
            }
            for (Pair<DBSObject> pair : pairs) {
                SchemaCompareSide.checkCanceled(monitor);
                if (isLeftOut(kind, pair)) {
                    filtered++;
                    continue;
                }
                SchemaCompareItem item = compareObjects(kind, pair.source(), pair.target());
                if (item != null) {
                    items.add(item);
                }
            }
            if (kind == SchemaCompareItem.Kind.ROUTINE) {
                holdUnreadRoutines(items, sourceObjects.get(kind), targetObjects.get(kind));
            }
        }
        SchemaCompareSide.checkCanceled(monitor);
        monitor.worked(1);
        monitor.done();
        return new SchemaCompareResult(source, target, sameDialect, items, tablePairs, filteredTables, nameMapper, indexNames, identical, notCompared,
            sourcePolicies, new SchemaCompareResult.LeftOut(filtered, filteredBySource, filteredByTarget, sourceSide.isOnlyTables(), targetSide.isOnlyTables(),
                List.copyOf(productsWithoutChecks), !sourcePolicies.complete(), !targetPolicies.complete()));
    }

    /**
     * Not read is not the same as having none: the comparison goes on and says that they weren't compared.
     */
    @NotNull
    private SQLSecurityPolicies readSecurityPolicies(@NotNull DBSObjectContainer container) throws DBException {
        try {
            return SQLSecurityPolicies.read(monitor, container);
        } catch (DBException e) {
            checkRefused(e);
            return new SQLSecurityPolicies(false, Map.of());
        }
    }

    /**
     * The objects besides tables that have their names among those of tables.
     */
    @NotNull
    private static List<DBSObject> getRelations(@NotNull Map<SchemaCompareItem.Kind, List<DBSObject>> objects) {
        return Stream.of(SchemaCompareItem.Kind.VIEW, SchemaCompareItem.Kind.SEQUENCE).flatMap(kind -> objects.get(kind).stream()).toList();
    }

    /**
     * Whether a filter of either side hides a pair. What one side hides is compared on neither: an object that only the other
     * side shows isn't known to be missing.
     */
    private boolean isLeftOut(@NotNull SchemaCompareItem.Kind kind, @NotNull Pair<DBSObject> pair) {
        boolean bySource = pair.source() == null ? sourceSide.hides(kind, Objects.requireNonNull(pair.target())) : sourceSide.isHidden(pair.source());
        boolean byTarget = pair.target() == null ? targetSide.hides(kind, Objects.requireNonNull(pair.source())) : targetSide.isHidden(pair.target());
        filteredBySource |= bySource;
        filteredByTarget |= byTarget;
        return bySource || byTarget;
    }

    /**
     * The pairs without the history tables that only one side has, if their temporal tables are compared: the server makes, changes
     * and drops a history table with its temporal table, whose difference says what is missing.
     */
    @NotNull
    private List<Pair<DBSObject>> withoutHistoryTables(@NotNull List<Pair<DBSObject>> pairs) throws DBException {
        if (!sameDialect) {
            return pairs;
        }
        Set<String> sourceHistory = new HashSet<>();
        Set<String> targetHistory = new HashSet<>();
        for (Pair<DBSObject> pair : pairs) {
            if (pair.source() != null && !isLeftOut(SchemaCompareItem.Kind.TABLE, pair)) {
                addHistoryTable(pair.source(), source, sourceHistory);
                if (pair.target() != null) {
                    addHistoryTable(pair.target(), target, targetHistory);
                }
            }
        }
        return pairs.stream().filter(pair -> pair.source() == null ? !targetHistory.contains(Objects.requireNonNull(pair.target()).getName())
            : pair.target() != null || !sourceHistory.contains(pair.source().getName())).toList();
    }

    private void addHistoryTable(@NotNull DBSObject table, @NotNull DBSObjectContainer schema, @NotNull Set<String> names) throws DBException {
        try {
            Map<String, String> versioning = toVersioning(readHiddenProperty(table, PROP_SYSTEM_VERSIONING));
            if (versioning != null && schema.getName().equals(versioning.get(VERSIONING_SCHEMA))) {
                names.add(versioning.get(VERSIONING_TABLE));
            }
        } catch (DBException e) {
            // The comparison of the table reads it again and holds it
            checkRefused(e);
        }
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Map<String, String> toVersioning(@Nullable Object value) {
        return (Map<String, String>) value;
    }

    /**
     * The history of a SQL Server temporal table ({@code VERSIONING_*}), null for another table. Fails when it can't be read.
     */
    @Nullable
    static Map<String, String> readSystemVersioning(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return toVersioning(readHiddenProperty(monitor, table, PROP_SYSTEM_VERSIONING));
    }

    /**
     * Whether a SQL Server table holds the old rows of a temporal table.
     */
    static boolean isHistoryTable(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return Boolean.TRUE.equals(readHiddenProperty(monitor, table, PROP_HISTORY_TABLE));
    }

    /**
     * The option that a temporal table is made with.
     *
     * @param historyTable the name to write, null for one that the server makes up
     */
    @NotNull
    static String getVersioningClause(@NotNull Map<String, String> versioning, @Nullable String historyTable) {
        List<String> arguments = new ArrayList<>();
        if (historyTable != null) {
            arguments.add("HISTORY_TABLE = " + historyTable); //$NON-NLS-1$
        }
        if (versioning.get(VERSIONING_RETENTION) != null) {
            arguments.add("HISTORY_RETENTION_PERIOD = " + versioning.get(VERSIONING_RETENTION)); //$NON-NLS-1$
        }
        return CLAUSE_SYSTEM_VERSIONING + " = ON" + (arguments.isEmpty() ? "" : " (" + String.join(", ", arguments) + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
    }

    private void compareSystemVersioning(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        String sourceVersioning = describeVersioning(sourceTable, source);
        String targetVersioning = describeVersioning(targetTable, target);
        if (!sourceVersioning.equals(targetVersioning)) {
            item.addDifference(SchemaCompareItem.Property.OPTIONS, sourceVersioning, targetVersioning);
        }
    }

    /**
     * {@code DURABILITY} of a SQL Server table that is memory-optimized, null for any other table.
     */
    @Nullable
    static String getMemoryDurability(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return (String) readHiddenProperty(monitor, table, PROP_MEMORY_DURABILITY);
    }

    /**
     * Compares whether the tables are memory-optimized, and holds the columns, keys and indexes that the script leaves alone then
     * ({@link SchemaCompareItem#isHeldInMemory}). A table can't be changed from the one to the other: where the sides differ, their
     * keys and indexes differ with them (a memory-optimized table has no clustered key), and a drop would lose what the other form
     * of the table can't get back. Where both are the same, the server takes a new index and refuses the changes of one.
     */
    private void compareMemory(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        String sourceDurability = (String) readHiddenProperty(sourceTable, PROP_MEMORY_DURABILITY);
        String targetDurability = (String) readHiddenProperty(targetTable, PROP_MEMORY_DURABILITY);
        if (sourceDurability == null && targetDurability == null) {
            return;
        }
        boolean same = Objects.equals(sourceDurability, targetDurability);
        if (!same) {
            item.addDifference(SchemaCompareItem.Property.OPTIONS, toMemoryOptions(sourceDurability), toMemoryOptions(targetDurability));
        }
        for (SchemaCompareItem child : item.getChildren()) {
            boolean held = switch (child.getKind()) {
                case PRIMARY_KEY, UNIQUE_KEY, INDEX -> switch (child.getStatus()) {
                    case ONLY_IN_SOURCE -> !same;
                    case ONLY_IN_TARGET -> true;
                    case DIFFERENT -> !child.getDifferences().stream().allMatch(SchemaScriptGenerator::isKeptWith);
                };
                case COLUMN -> !same && child.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET;
                case CHECK -> true;
                default -> false;
            };
            if (held) {
                child.setHeldInMemory();
            }
        }
    }

    @NotNull
    private static String toMemoryOptions(@Nullable String durability) {
        return durability == null ? "" : CLAUSE_MEMORY_OPTIMIZED + ", DURABILITY = " + durability; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Whether a table's difference is that of {@link #compareMemory}.
     */
    static boolean isMemoryOptions(@NotNull SchemaCompareItem.Difference difference) {
        return difference.property() == SchemaCompareItem.Property.OPTIONS && Stream.of(difference.sourceValue(), difference.targetValue())
            .anyMatch(value -> value != null && value.startsWith(CLAUSE_MEMORY_OPTIMIZED));
    }

    /**
     * The history table without its schema if that is the compared one, and without a name that the server made up.
     */
    @NotNull
    private String describeVersioning(@NotNull DBSEntity table, @NotNull DBSObjectContainer schema) throws DBException {
        Map<String, String> versioning = toVersioning(readHiddenProperty(table, PROP_SYSTEM_VERSIONING));
        if (versioning == null) {
            return ""; //$NON-NLS-1$
        }
        String name = versioning.get(VERSIONING_TABLE);
        boolean sameSchema = schema.getName().equals(versioning.get(VERSIONING_SCHEMA));
        return getVersioningClause(versioning, !sameSchema ? versioning.get(VERSIONING_SCHEMA) + "." + name //$NON-NLS-1$
            : versioning.containsKey(VERSIONING_SYSTEM_NAMED) ? null : name);
    }

    private void addFilteredTable(@NotNull Pair<DBSObject> pair) {
        if (pair.source() != null && pair.target() != null) {
            // Both are there: a new foreign key can refer to it
            tablePairs.put((DBSEntity) pair.source(), (DBSEntity) pair.target());
        } else {
            filteredTables.add((DBSEntity) (pair.source() != null ? pair.source() : pair.target()));
        }
    }

    //////////////////////////////////////////////////////////
    // Reading

    @NotNull
    private Map<SchemaCompareItem.Kind, List<DBSObject>> readObjects(@NotNull SchemaCompareSide side) throws DBException {
        Map<SchemaCompareItem.Kind, List<DBSObject>> objects = side.getObjects();
        Set<DBSObject> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(side.getNode(), objects, seen, 0);
        for (DBXTreeItem item : side.readFilters()) {
            for (Object object : side.getNode().readItemObjects(monitor, item)) {
                if (object instanceof DBSObject hidden && addObject(hidden, objects, seen)) {
                    side.addHidden(hidden);
                }
            }
        }
        SchemaCompareSide.checkCanceled(monitor);
        return objects;
    }

    private void collect(
        @NotNull DBNDatabaseNode node,
        @NotNull Map<SchemaCompareItem.Kind, List<DBSObject>> objects,
        @NotNull Set<DBSObject> seen,
        int depth
    ) throws DBException {
        DBNDatabaseNode[] children = node.getChildren(monitor);
        if (children == null) {
            return;
        }
        for (DBNDatabaseNode child : children) {
            SchemaCompareSide.checkCanceled(monitor);
            if (child instanceof DBNDatabaseFolder) {
                if (depth < MAX_FOLDER_DEPTH) {
                    collect(child, objects, seen, depth + 1);
                }
            } else {
                // Other items (data types, packages, ...) are not compared; a table's parts are read with the model API
                addObject(child.getObject(), objects, seen);
            }
        }
    }

    private boolean addObject(
        @Nullable DBSObject object,
        @NotNull Map<SchemaCompareItem.Kind, List<DBSObject>> objects,
        @NotNull Set<DBSObject> seen
    ) throws DBException {
        SchemaCompareItem.Kind kind = classify(object);
        // The internal tables of another one (of a virtual table of SQLite, a nested table of Oracle) are made and dropped with it
        if (kind == SchemaCompareItem.Kind.TABLE && Boolean.TRUE.equals(readHiddenProperty(object, PROP_SHADOW_TABLE))) {
            return false;
        }
        if (kind != null && !isHidden(object) && !(kind == SchemaCompareItem.Kind.SEQUENCE && isColumnSequence(object)) && seen.add(object)) {
            return objects.get(kind).add(object);
        }
        return false;
    }

    /**
     * Whether a sequence is made by a column's definition (identity, serial), so it is created and dropped with the column.
     * SQLite has no other ones: they are the counters of its AUTOINCREMENT columns.
     */
    private boolean isColumnSequence(@NotNull DBSObject sequence) throws DBException {
        if (sequence.getDataSource() != null
            && SchemaScriptGenerator.DIALECT_SQLITE.equals(sequence.getDataSource().getSQLDialect().getDialectId())) {
            return true;
        }
        try {
            Object column = readProperty(monitor, sequence, SEQUENCE_COLUMN_PROPERTIES);
            return column != null && !CommonUtils.isEmptyTrimmed(column.toString());
        } catch (DBException e) {
            // Its comparison reads it again and holds it (checkSequence)
            checkRefused(e);
            return false;
        }
    }

    @Nullable
    private static SchemaCompareItem.Kind classify(@Nullable DBSObject object) {
        // Before tables: a PostgreSQL sequence is a table too (PostgreSequence extends PostgreTableBase)
        if (object instanceof DBSSequence) {
            return SchemaCompareItem.Kind.SEQUENCE;
        }
        if (object instanceof DBSView || object instanceof DBSTable table && table.isView()) {
            return SchemaCompareItem.Kind.VIEW;
        }
        if (object instanceof DBSTable) {
            return SchemaCompareItem.Kind.TABLE;
        }
        if (object instanceof DBSProcedure) {
            return SchemaCompareItem.Kind.ROUTINE;
        }
        return null;
    }

    private static boolean isHidden(@Nullable Object object) {
        return object == null || DBUtils.isHiddenObject(object) || object instanceof DBPSystemObject systemObject && systemObject.isSystem();
    }

    /**
     * Reads the keys of the generic model's routines whose server tells the routines of one name apart by their input
     * argument types (the meta model's {@code supportsOverloadedProcedureNames}): {@code f_ov(integer, text)}, as an
     * overloaded routine of a dedicated model is keyed ({@link DBPOverloadedObject}). The types are read for each container
     * at once (the meta model's {@code getProcedureArgumentTypes}: one query per schema on PostgreSQL). Routines of other
     * servers keep their names as keys and their parameters are not read.
     */
    private void readRoutineKeys(@NotNull List<DBSObject> routines) throws DBException {
        Map<GenericStructContainer, List<GenericProcedure>> byContainer = new LinkedHashMap<>();
        for (DBSObject routine : routines) {
            if (routine instanceof GenericProcedure procedure && procedure.getDataSource().getMetaModel().supportsOverloadedProcedureNames()) {
                byContainer.computeIfAbsent(procedure.getContainer(), c -> new ArrayList<>()).add(procedure);
            }
        }
        for (Map.Entry<GenericStructContainer, List<GenericProcedure>> entry : byContainer.entrySet()) {
            List<GenericProcedure> procedures = entry.getValue();
            Map<GenericProcedure, String> types = procedures.get(0).getDataSource().getMetaModel()
                .getProcedureArgumentTypes(monitor, entry.getKey(), procedures);
            for (GenericProcedure procedure : procedures) {
                routineKeys.put(procedure, procedure.getName() + "(" + CommonUtils.notEmpty(types.get(procedure)) + ")"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
    }

    /**
     * The name objects are matched by: routines with their argument types (overloads share a name).
     */
    @NotNull
    private String getObjectKey(@NotNull DBSObject object) {
        if (object instanceof DBPOverloadedObject overloaded && !CommonUtils.isEmpty(overloaded.getOverloadedName())) {
            return overloaded.getOverloadedName();
        }
        String routineKey = routineKeys.get(object);
        return routineKey != null ? routineKey : object.getName();
    }

    /**
     * The key ({@link #getObjectKey}) a top-level object is matched by. A source routine's argument types get the target's
     * schema names, as its definition does: PostgreSQL {@code f(s1.dom)} of {@code s1} is {@code f(s2.dom)} once the
     * script has made it in {@code s2}.
     */
    @NotNull
    private String getMatchKey(@NotNull DBSObject object, boolean source) {
        String key = getObjectKey(object);
        return source && (object instanceof DBPOverloadedObject || routineKeys.containsKey(object)) ? nameMapper.remap(key) : key;
    }

    /**
     * A key without the target dialect's identifier quotes: PostgreSQL quotes a type name in a routine's key once the
     * connection has read its types (they become keywords of its dialect), so one connection may write {@code f(s2."dom")}
     * where another writes {@code f(s2.dom)}.
     */
    @NotNull
    private String stripQuotes(@NotNull String key) {
        String result = key;
        DBPDataSource dataSource = target.getDataSource();
        String[][] quotes = dataSource == null ? null : dataSource.getSQLDialect().getIdentifierQuoteStrings();
        if (quotes != null) {
            for (String[] pair : quotes) {
                for (String quote : pair) {
                    if (!CommonUtils.isEmpty(quote)) {
                        result = result.replace(quote, ""); //$NON-NLS-1$
                    }
                }
            }
        }
        return result;
    }

    /**
     * Pairs objects by the keys, in order: a key is tried on the objects the earlier keys left unmatched. Sources come
     * first in their order, then the targets without a source.
     */
    @NotNull
    private static <T> List<Pair<T>> match(
        @NotNull List<? extends T> sources,
        @NotNull List<? extends T> targets,
        @NotNull List<Function<T, String>> keys
    ) {
        Map<T, T> matched = new IdentityHashMap<>();
        List<T> unmatchedTargets = new ArrayList<>(targets);
        for (Function<T, String> key : keys) {
            Map<String, Deque<T>> byKey = new HashMap<>();
            for (T target : unmatchedTargets) {
                String value = key.apply(target);
                if (value != null) {
                    byKey.computeIfAbsent(value, k -> new ArrayDeque<>()).add(target);
                }
            }
            for (T source : sources) {
                if (matched.containsKey(source)) {
                    continue;
                }
                String value = key.apply(source);
                Deque<T> candidates = value == null ? null : byKey.get(value);
                if (candidates != null && !candidates.isEmpty()) {
                    T target = candidates.poll();
                    matched.put(source, target);
                    unmatchedTargets.remove(target);
                }
            }
        }
        List<Pair<T>> pairs = new ArrayList<>();
        for (T source : sources) {
            pairs.add(new Pair<>(source, matched.get(source)));
        }
        for (T target : unmatchedTargets) {
            pairs.add(new Pair<>(null, target));
        }
        return pairs;
    }

    //////////////////////////////////////////////////////////
    // Top-level objects

    /**
     * An object that the server refuses to read (a missing right, dropped meanwhile, a view that is invalid now) is held
     * ({@link SchemaCompareItem#getUnreadReason}): it must not stop the comparison of all others. An error that would hit the
     * others too ends it ({@link #checkRefused}).
     */
    @Nullable
    private SchemaCompareItem compareObjects(
        @NotNull SchemaCompareItem.Kind kind,
        @Nullable DBSObject sourceObject,
        @Nullable DBSObject targetObject
    ) throws DBException {
        SchemaCompareItem.Status status = targetObject == null ? SchemaCompareItem.Status.ONLY_IN_SOURCE
            : sourceObject == null ? SchemaCompareItem.Status.ONLY_IN_TARGET : SchemaCompareItem.Status.DIFFERENT;
        SchemaCompareItem item = new SchemaCompareItem(
            kind, getObjectKey(Objects.requireNonNull(targetObject == null ? sourceObject : targetObject)), status, sourceObject, targetObject);
        try {
            if (kind == SchemaCompareItem.Kind.SEQUENCE) {
                checkSequence(sourceObject);
                checkSequence(targetObject);
            }
            if (sourceObject != null && targetObject != null) {
                compareObjects(item, kind, sourceObject, targetObject);
                if (item.getChildren().isEmpty() && item.getDifferences().isEmpty()) {
                    return null;
                }
            }
        } catch (DBException e) {
            checkRefused(e);
            item.setUnread(getReason(e));
        }
        return item;
    }

    private void compareObjects(
        @NotNull SchemaCompareItem item,
        @NotNull SchemaCompareItem.Kind kind,
        @NotNull DBSObject sourceObject,
        @NotNull DBSObject targetObject
    ) throws DBException {
        switch (kind) {
            case TABLE -> {
                tablePairs.put((DBSEntity) sourceObject, (DBSEntity) targetObject);
                compareTable(item, (DBSEntity) sourceObject, (DBSEntity) targetObject);
            }
            case SEQUENCE -> compareSequence(item, (DBSSequence) sourceObject, (DBSSequence) targetObject);
            case VIEW -> compareView(item, sourceObject, targetObject);
            default -> compareDefinition(item, sourceObject, targetObject);
        }
    }

    /**
     * Reads the values of a sequence and the column it belongs to, also of one on a single side: without them it can be neither
     * made nor dropped. Some drivers read the values lazily with a monitor (PostgreSequence.getAdditionalInfo) and the
     * DBSSequence getters return unread zeros; making the definition reads them, as the View DDL command does.
     */
    private void checkSequence(@Nullable DBSObject sequence) throws DBException {
        if (sequence != null) {
            readProperty(monitor, sequence, SEQUENCE_COLUMN_PROPERTIES);
            if (sameDialect) {
                readDefinition(monitor, sequence);
            }
        }
    }

    /**
     * Throws an error that isn't about the object that was read: the connection is lost, a timeout, a cancel, or a transaction
     * that takes no more statements. All other reads would fail as well.
     */
    private void checkRefused(@NotNull DBException error) throws DBException {
        checkRefused(monitor, error, source, target);
    }

    /**
     * @param sides one of them was read: their drivers know what the error means when it doesn't have the driver itself
     */
    static void checkRefused(@NotNull DBRProgressMonitor monitor, @NotNull DBException error, @NotNull DBSObject... sides) throws DBException {
        List<DBPDataSource> dataSources = new ArrayList<>();
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof DBCConnectException) {
                throw error;
            }
            if (cause instanceof DBDatabaseException databaseError && databaseError.getDataSource() != null && dataSources.isEmpty()) {
                dataSources.add(databaseError.getDataSource());
            }
        }
        if (dataSources.isEmpty()) {
            for (DBSObject side : sides) {
                dataSources.add(side.getDataSource());
            }
        }
        for (DBPDataSource dataSource : dataSources) {
            if (monitor.isCanceled() || DBExecUtils.isAnswerLost(dataSource, error) || DBExecUtils.isExecutionCanceled(dataSource, error)
                || DBExecUtils.discoverErrorType(dataSource, error) == DBPErrorAssistant.ErrorType.TRANSACTION_ABORTED) {
                throw error;
            }
        }
        log.debug("The server refused to read an object of the schema compare", error); //$NON-NLS-1$
    }

    /**
     * The first line of the error for a comment of the script, with that of its cause when it doesn't say it.
     */
    @NotNull
    static String getReason(@NotNull DBException error) {
        String reason = CommonUtils.notEmpty(GeneralUtils.getFirstMessage(error)).strip().lines().findFirst().orElse(""); //$NON-NLS-1$
        String cause = CommonUtils.notEmpty(GeneralUtils.getFirstMessage(CommonUtils.getRootCause(error))).strip().lines().findFirst().orElse(""); //$NON-NLS-1$
        return reason.contains(cause) ? reason : reason + ": " + cause; //$NON-NLS-1$
    }

    /**
     * Views, routines and triggers: their source text, between the same database type only.
     */
    private void compareDefinition(@NotNull SchemaCompareItem item, @NotNull DBSObject sourceObject, @NotNull DBSObject targetObject) throws DBException {
        Boolean same = isSameDefinition(sourceObject, targetObject);
        if (same == null) {
            notCompared++;
        } else if (!same) {
            item.addDifference(SchemaCompareItem.Property.DEFINITION, null, null);
        }
        compareDescription(item, sourceObject, targetObject);
        if (Boolean.TRUE.equals(same) && item.getDifferences().isEmpty()) {
            identical++;
        }
    }

    /**
     * Adds a description difference when the two objects' descriptions ({@link #readDescription}) differ, in the same
     * database type only: between types a description is not copied (as definitions are not). Not when both
     * descriptions are part of their objects' own definitions ({@link #isInDefinition}): the definition compare has them.
     * A description that the server refuses to read is left alone, the rest of the object is compared.
     */
    private void compareDescription(@NotNull SchemaCompareItem item, @NotNull DBSObject sourceObject, @NotNull DBSObject targetObject) throws DBException {
        if (!sameDialect) {
            return;
        }
        String sourceDescription;
        String targetDescription;
        try {
            sourceDescription = readDescription(monitor, sourceObject);
            targetDescription = readDescription(monitor, targetObject);
        } catch (DBException e) {
            checkRefused(e);
            item.setDescriptionUnread(getReason(e));
            return;
        }
        if (Objects.equals(sourceDescription, targetDescription)
            || isInDefinition(sourceObject, sourceDescription) && isInDefinition(targetObject, targetDescription)) {
            return;
        }
        item.addDifference(SchemaCompareItem.Property.DESCRIPTION, sourceDescription, targetDescription);
    }

    /**
     * Whether a view's, routine's or trigger's description is text of its definition: Oracle's trigger description is
     * its header ({@code ALL_TRIGGERS.DESCRIPTION}, with the table as the CREATE named it, so the schema differs where the
     * mapped definitions are the same), and MySQL's routine definition carries its COMMENT clause. Asked of both sides,
     * so a description added or removed is still a difference.
     */
    private boolean isInDefinition(@NotNull DBSObject object, @Nullable String description) throws DBException {
        if (description == null) {
            return false;
        }
        if (!(object instanceof DBSView || object instanceof DBSTable table && table.isView() || object instanceof DBSProcedure
            || object instanceof DBSTrigger)) {
            return false;
        }
        String definition = readDefinition(monitor, object);
        return definition != null && definition.contains(description);
    }

    /**
     * The object's description, or null when it has none (an empty one is none): the driver's description property
     * ({@link #DESCRIPTION_PROPERTIES}, read with the monitor, as some drivers load it lazily: Oracle comments, the MySQL
     * table status), else the model's description.
     */
    @Nullable
    static String readDescription(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        Object value = readProperty(monitor, object, DESCRIPTION_PROPERTIES);
        String text = value != null ? value.toString() : object.getDescription();
        return CommonUtils.isEmpty(text) ? null : text;
    }

    /**
     * Whether the two objects have the same source text (the source's schema names mapped, the target's qualifiers aside);
     * null when it is not compared: different database types, or a side without a definition.
     */
    @Nullable
    private Boolean isSameDefinition(@NotNull DBSObject sourceObject, @NotNull DBSObject targetObject) throws DBException {
        if (!sameDialect) {
            return null;
        }
        String sourceText = readDefinition(monitor, sourceObject);
        String targetText = readDefinition(monitor, targetObject);
        if (sourceText == null || targetText == null) {
            return null;
        }
        return DefinitionText.isSame(
            targetObject.getDataSource(), nameMapper.unqualify(nameMapper.remap(sourceText)), nameMapper.unqualify(targetText));
    }

    /**
     * A view: its definition, and when that is the same, the indexes it makes apart from it ({@link DBSView#getViewIndexes},
     * SQL Server indexed views) as INDEX children, as a table's. A view whose definition differs gets no index children: the
     * script replaces it and writes all the source's indexes after it (ALTER VIEW drops them), and its selection would follow
     * its children.
     */
    private void compareView(@NotNull SchemaCompareItem item, @NotNull DBSObject sourceView, @NotNull DBSObject targetView) throws DBException {
        Boolean same = isSameDefinition(sourceView, targetView);
        if (same == null) {
            notCompared++;
        } else if (!same) {
            checkLazyDescriptions(sourceView);
            checkLazyDescriptions(targetView);
            item.addDifference(SchemaCompareItem.Property.DEFINITION, null, null);
        } else {
            // The names a user gave them, which index hints use: matched by name only, so a renamed index is a difference
            compareIndexes(item, getViewIndexes(monitor, sourceView), getViewIndexes(monitor, targetView), Set.of(),
                List.of(DBSObject::getName, i -> i.getName().toLowerCase(Locale.ROOT)), true);
        }
        compareSecurityPolicies(item, sourceView, targetView);
        compareDescription(item, sourceView, targetView);
        if (Boolean.TRUE.equals(same) && item.getChildren().isEmpty() && item.getDifferences().isEmpty()) {
            identical++;
        }
    }

    /**
     * Fails when a description of a view or of its columns can't be read. Oracle's view definition has them, and a comment with
     * the error in place of an unread one: that alone makes the definition differ.
     */
    private void checkLazyDescriptions(@NotNull DBSObject view) throws DBException {
        if (view instanceof DBPObjectWithLazyDescription lazyView) {
            lazyView.getDescription(monitor);
            if (view instanceof DBSEntity entity) {
                for (DBSEntityAttribute column : getColumns(monitor, entity)) {
                    if (column instanceof DBPObjectWithLazyDescription lazyColumn) {
                        lazyColumn.getDescription(monitor);
                    }
                }
            }
        }
    }

    private void compareSequence(@NotNull SchemaCompareItem item, @NotNull DBSSequence sourceSequence, @NotNull DBSSequence targetSequence) throws DBException {
        if (!sameDialect) {
            notCompared++;
            return;
        }
        // The current value is data, not structure
        compareValue(item, SchemaCompareItem.Property.INCREMENT, sourceSequence.getIncrementBy(), targetSequence.getIncrementBy());
        compareValue(item, SchemaCompareItem.Property.MIN_VALUE, sourceSequence.getMinValue(), targetSequence.getMinValue());
        compareValue(item, SchemaCompareItem.Property.MAX_VALUE, sourceSequence.getMaxValue(), targetSequence.getMaxValue());
        // The type, with both values and apart from the options below, most of which a driver lets change on a saved
        // sequence and the type not (PostgreSQL, SQL Server). The source's schema is the target's, as in its definition
        // (alias type s.id is t.id).
        Object sourceType = readProperty(monitor, sourceSequence, SEQUENCE_TYPE_PROPERTIES);
        Object targetType = readProperty(monitor, targetSequence, SEQUENCE_TYPE_PROPERTIES);
        if (sourceType != null && targetType != null && !isSameSequenceType(nameMapper.remap(sourceType.toString()), targetType.toString())) {
            item.addDifference(SchemaCompareItem.Property.TYPE, sourceType.toString(), targetType.toString());
        }
        // The driver's other options (cache, cycle, order, Oracle KEEP/SCALE/SESSION): one "definition" difference, the DDL
        // of both sides shows which clause
        for (ObjectPropertyDescriptor option : getChangedSequenceOptions(monitor, sourceSequence, targetSequence).keySet()) {
            if (!SEQUENCE_VALUE_PROPERTIES.containsValue(option.getId()) && !SEQUENCE_TYPE_PROPERTIES.contains(option.getId())) {
                item.addDifference(SchemaCompareItem.Property.DEFINITION, null, null);
                break;
            }
        }
        if (item.getDifferences().isEmpty()) {
            identical++;
        }
    }

    /**
     * The options of the target sequence that differ from the source's, each with the source's value, in the driver's
     * property order. Options are the properties the driver lets change on a saved sequence (updatable: what its manager
     * writes ALTER SEQUENCE clauses for, as in the Properties view) except the name, the comment and the
     * {@link #SEQUENCE_POSITION_PROPERTIES}; a property that shows on neither side (Oracle EXTEND without SCALE, an Oracle
     * flag the server does not have) is none. Empty when the two sequences are of different classes.
     */
    @NotNull
    static Map<ObjectPropertyDescriptor, Object> getChangedSequenceOptions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject source,
        @NotNull DBSObject target
    ) throws DBException {
        Map<ObjectPropertyDescriptor, Object> changed = new LinkedHashMap<>();
        Class<?> sequenceClass = ObjectAttributeDescriptor.getObjectClass(target);
        if (ObjectAttributeDescriptor.getObjectClass(source) != sequenceClass) {
            return changed;
        }
        // Without a command context the source lets every property be edited: isEditable then says whether the driver
        // allows it on a saved object. The class's annotations, not a property collector: the collector leaves out a property
        // its visibility rule hides on that one object.
        PropertySourceEditable probe = new PropertySourceEditable(target, target);
        for (ObjectPropertyDescriptor property : ObjectAttributeDescriptor.extractAnnotations(probe, sequenceClass, null, null, false)) {
            if (property.isHidden() || property.isNameProperty() || DBConstants.PROP_ID_DESCRIPTION.equals(property.getId())
                || SEQUENCE_POSITION_PROPERTIES.contains(property.getId()) || !property.isEditable(target)
                || !property.isPropertyVisible(source, source) && !property.isPropertyVisible(target, target)) {
                continue;
            }
            Object sourceValue = readHiddenValue(monitor, source, property);
            if (!isSameValue(sourceValue, readHiddenValue(monitor, target, property))) {
                changed.put(property, sourceValue);
            }
        }
        return changed;
    }

    /**
     * Whether two sequence types ({@link #SEQUENCE_TYPE_PROPERTIES}, the source's schema already mapped) are the same:
     * the same text without spaces and letter case, or the same type of a schema with its quotes aside
     * ({@link #isSameSchemaType}) and the same text in parentheses.
     */
    private boolean isSameSequenceType(@NotNull String sourceType, @NotNull String targetType) {
        if (normalizeType(sourceType).equals(normalizeType(targetType))) {
            return true;
        }
        DBPDataSource dataSource = target.getDataSource();
        return dataSource != null && getModifiers(sourceType).equals(getModifiers(targetType)) && isSameSchemaType(dataSource,
            SQLUtils.stripColumnTypeModifiers(sourceType).trim(), SQLUtils.stripColumnTypeModifiers(targetType).trim());
    }

    private static boolean isSameValue(@Nullable Object sourceValue, @Nullable Object targetValue) {
        if (sourceValue instanceof Number sourceNumber && targetValue instanceof Number targetNumber) {
            // A driver may give one value as Long here and BigDecimal there
            return new BigDecimal(sourceNumber.toString()).compareTo(new BigDecimal(targetNumber.toString())) == 0;
        }
        return Objects.equals(sourceValue, targetValue);
    }

    private static void compareValue(@NotNull SchemaCompareItem item, @NotNull SchemaCompareItem.Property property, @Nullable Number sourceValue, @Nullable Number targetValue) {
        String sourceText = sourceValue == null ? null : sourceValue.toString();
        String targetText = targetValue == null ? null : targetValue.toString();
        if (!Objects.equals(sourceText, targetText)) {
            item.addDifference(property, sourceText, targetText);
        }
    }

    /**
     * The object's CREATE statement as the "View DDL" command shows it, or null if the object has none. A text that is
     * only comments is none: drivers put a comment in place of a definition the server does not give (SQL Server
     * encrypted modules, "-- … definition not available"), and it is neither compared nor written as a statement.
     */
    @Nullable
    public static String readDefinition(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        return readDefinition(monitor, object, new HashMap<>());
    }

    /**
     * {@link #readDefinition(DBRProgressMonitor, DBSObject)} with the DDL options of the object.
     */
    @Nullable
    static String readDefinition(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object, @NotNull Map<String, Object> options) throws DBException {
        if (!(object instanceof DBPScriptObject scriptObject)) {
            return null;
        }
        String text = scriptObject.getObjectDefinitionText(monitor, options);
        if (CommonUtils.isEmptyTrimmed(text)
            || (object.getDataSource() != null && CommonUtils.isEmptyTrimmed(SQLUtils.stripComments(object.getDataSource().getSQLDialect(), text)))) {
            return null;
        }
        return text.strip();
    }

    //////////////////////////////////////////////////////////
    // Tables

    private void compareTable(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        compareDescription(item, sourceTable, targetTable);
        compareColumns(item, sourceTable, targetTable);
        if (sameDialect) {
            compareSystemVersioning(item, sourceTable, targetTable);
            compareOptions(item, sourceTable, targetTable, PROP_HEAP_OPTIONS);
            compareStoredDefinitions(item, sourceTable, targetTable);
        }
        compareCheckConstraints(item, sourceTable, targetTable);
        comparePrimaryKeys(item, sourceTable, targetTable);
        List<DBSEntityConstraint> indexKeys = compareUniqueKeys(item, sourceTable, targetTable);
        compareForeignKeys(item, sourceTable, targetTable);
        if (sourceTable instanceof DBSTable sourceRdb && targetTable instanceof DBSTable targetRdb) {
            compareIndexes(item, sourceTable, targetTable, sourceRdb, targetRdb, indexKeys);
            compareTriggers(item, sourceRdb, targetRdb);
        }
        compareRowSecurity(item, sourceTable, targetTable);
        compareSecurityPolicies(item, sourceTable, targetTable);
        if (sameDialect) {
            compareMemory(item, sourceTable, targetTable);
        }
        holdUnread(item, sourceTable, targetTable);
        if (item.getChildren().isEmpty() && item.getDifferences().isEmpty()) {
            identical++;
        }
    }

    /**
     * What a side could not read of the table is not missing there: neither a DROP nor a CREATE may come of it. Of the columns
     * those on one side only are held; of the keys and indexes all, since an index without its key looks like one of its own. When
     * columns are unread, the keys and indexes are only made, never dropped or made again. A CHECK constraint without its condition
     * (SQL Server doesn't show it to every login) may be any of the other side's. A default or expression it doesn't show was not
     * compared ({@link #compareColumns}).
     */
    private void holdUnread(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        List<DBSPartiallyRead.UnreadPart> sourceParts = readUnreadParts(monitor, sourceTable);
        List<DBSPartiallyRead.UnreadPart> targetParts = readUnreadParts(monitor, targetTable);
        List<String> sourceChecks = getUnreadChecks(sourceTable, targetTable);
        List<String> targetChecks = getUnreadChecks(targetTable, sourceTable);
        boolean checksUnread = !sourceChecks.isEmpty() || !targetChecks.isEmpty();
        List<String> sourceNames = getHiddenDefinitions(monitor, sourceTable);
        List<String> targetNames = getHiddenDefinitions(monitor, targetTable);
        if (sourceParts.isEmpty() && targetParts.isEmpty() && !checksUnread && sourceNames.isEmpty() && targetNames.isEmpty()) {
            return;
        }
        Set<DBSPartiallyRead.Part> sourceUnread = getParts(sourceParts);
        Set<DBSPartiallyRead.Part> targetUnread = getParts(targetParts);
        Set<DBSPartiallyRead.Part> unread = EnumSet.copyOf(sourceUnread);
        unread.addAll(targetUnread);
        for (SchemaCompareItem child : item.getChildren()) {
            boolean held = switch (child.getKind()) {
                case COLUMN -> switch (child.getStatus()) {
                    case ONLY_IN_TARGET -> sourceUnread.contains(DBSPartiallyRead.Part.COLUMN);
                    case ONLY_IN_SOURCE -> targetUnread.contains(DBSPartiallyRead.Part.COLUMN);
                    case DIFFERENT -> false;
                };
                case PRIMARY_KEY, UNIQUE_KEY, INDEX -> unread.contains(DBSPartiallyRead.Part.CONSTRAINT)
                    || unread.contains(DBSPartiallyRead.Part.INDEX) || isHeldByColumns(child, unread);
                case CHECK -> checksUnread || unread.contains(DBSPartiallyRead.Part.CONSTRAINT) || isHeldByColumns(child, unread);
                case FOREIGN_KEY -> unread.contains(DBSPartiallyRead.Part.FOREIGN_KEY) || isHeldByColumns(child, unread);
                default -> false;
            };
            if (held) {
                child.setUnread();
            }
        }
        sourceNames.addAll(sourceChecks);
        targetNames.addAll(targetChecks);
        item.addDifference(SchemaCompareItem.Property.UNREAD, joinNames(getNames(sourceParts), sourceNames), joinNames(getNames(targetParts), targetNames));
    }

    @Nullable
    private static String joinNames(@Nullable String names, @NotNull List<String> others) {
        return others.isEmpty() ? names : (names == null ? "" : names + ", ") + String.join(", ", others); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * The clause of a column that the server says it has without its definition: {@code DEFAULT} or {@link #CLAUSE_COMPUTED}
     * (SQL Server, for a login without VIEW DEFINITION), or null.
     */
    @Nullable
    static String getHiddenDefinition(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return readHiddenProperty(monitor, column, PROP_HIDDEN_DEFINITION) instanceof String clause ? clause : null;
    }

    /**
     * {@link #getHiddenDefinition} of all columns of a table, each after the name of its column.
     */
    @NotNull
    static List<String> getHiddenDefinitions(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<String> definitions = new ArrayList<>();
        for (DBSEntityAttribute column : getColumns(monitor, table)) {
            String clause = getHiddenDefinition(monitor, column);
            if (clause != null) {
                definitions.add(column.getName() + " " + clause); //$NON-NLS-1$
            }
        }
        return definitions;
    }

    @NotNull
    private List<String> getUnreadChecks(@NotNull DBSEntity table, @NotNull DBSEntity otherTable) throws DBException {
        if (!hasCheckConstraints(table) || !hasCheckConstraints(otherTable)) {
            return List.of();
        }
        return isChecksHidden(monitor, table) ? List.of(SchemaScriptGenerator.CLAUSE_CHECK)
            : readCheckConstraints(monitor, table).stream().filter(Check::isUnread).map(Check::name).toList();
    }

    /**
     * A routine whose parameters could not all be read may be any routine of its name: none of that name is dropped, made or
     * replaced, unless both sides have the same known signature.
     */
    private static void holdUnreadRoutines(
        @NotNull List<SchemaCompareItem> items,
        @NotNull List<DBSObject> sourceRoutines,
        @NotNull List<DBSObject> targetRoutines
    ) {
        Set<String> unreadNames = new HashSet<>();
        for (List<DBSObject> routines : List.of(sourceRoutines, targetRoutines)) {
            for (DBSObject routine : routines) {
                if (!DBSPartiallyRead.of(routine).isEmpty()) {
                    unreadNames.add(routine.getName().toLowerCase(Locale.ROOT));
                }
            }
        }
        for (SchemaCompareItem item : items) {
            DBSObject routine = item.getTarget() != null ? item.getTarget() : item.getSource();
            if (item.getKind() == SchemaCompareItem.Kind.ROUTINE && routine != null
                && unreadNames.contains(routine.getName().toLowerCase(Locale.ROOT))
                && (item.getStatus() != SchemaCompareItem.Status.DIFFERENT
                    || !DBSPartiallyRead.of(item.getSource()).isEmpty() || !DBSPartiallyRead.of(item.getTarget()).isEmpty())) {
                item.setUnread();
            }
        }
    }

    private static boolean isHeldByColumns(@NotNull SchemaCompareItem item, @NotNull Set<DBSPartiallyRead.Part> unread) {
        return unread.contains(DBSPartiallyRead.Part.COLUMN) && item.getStatus() != SchemaCompareItem.Status.ONLY_IN_SOURCE;
    }

    @NotNull
    private static Set<DBSPartiallyRead.Part> getParts(@NotNull List<DBSPartiallyRead.UnreadPart> parts) {
        Set<DBSPartiallyRead.Part> result = EnumSet.noneOf(DBSPartiallyRead.Part.class);
        parts.forEach(part -> result.add(part.part()));
        return result;
    }

    @Nullable
    static String getNames(@NotNull List<DBSPartiallyRead.UnreadPart> parts) {
        return parts.isEmpty() ? null : String.join(", ", parts.stream().map(DBSPartiallyRead.UnreadPart::name).distinct().toList()); //$NON-NLS-1$
    }

    /**
     * Reads all parts of a table and returns those that could not be read.
     */
    @NotNull
    static List<DBSPartiallyRead.UnreadPart> readUnreadParts(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        if (!(table instanceof DBSPartiallyRead)) {
            return List.of();
        }
        table.getAttributes(monitor);
        table.getConstraints(monitor);
        table.getAssociations(monitor);
        if (table instanceof DBSTable rdbTable) {
            rdbTable.getIndexes(monitor);
        }
        return DBSPartiallyRead.of(table);
    }

    @NotNull
    static List<DBSEntityAttribute> getColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<DBSEntityAttribute> columns = new ArrayList<>();
        for (DBSEntityAttribute attribute : CommonUtils.safeCollection(table.getAttributes(monitor))) {
            if (!DBUtils.isHiddenObject(attribute)) {
                columns.add(attribute);
            }
        }
        return columns;
    }

    /**
     * The columns that a table of the same database type gets: also the hidden period columns of a SQL Server temporal table.
     */
    @NotNull
    static List<DBSEntityAttribute> getColumns(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        boolean sameDialect
    ) throws DBException {
        if (!sameDialect) {
            return getColumns(monitor, table);
        }
        List<DBSEntityAttribute> columns = new ArrayList<>();
        for (DBSEntityAttribute attribute : CommonUtils.safeCollection(table.getAttributes(monitor))) {
            if (!DBUtils.isHiddenObject(attribute) || readHiddenProperty(monitor, attribute, PROP_PERIOD_CLAUSE) != null) {
                columns.add(attribute);
            }
        }
        return columns;
    }

    private void compareColumns(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        List<Pair<DBSEntityAttribute>> pairs = match(getColumns(monitor, sourceTable, sameDialect), getColumns(monitor, targetTable, sameDialect),
            List.of(DBSObject::getName, a -> a.getName().toLowerCase(Locale.ROOT)));
        for (Pair<DBSEntityAttribute> pair : pairs) {
            DBSEntityAttribute sourceColumn = pair.source();
            DBSEntityAttribute targetColumn = pair.target();
            if (targetColumn == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.COLUMN, Objects.requireNonNull(sourceColumn).getName(),
                    SchemaCompareItem.Status.ONLY_IN_SOURCE, sourceColumn, null));
                continue;
            }
            if (sourceColumn == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.COLUMN, targetColumn.getName(),
                    SchemaCompareItem.Status.ONLY_IN_TARGET, null, targetColumn));
                continue;
            }
            String sourceHidden = getHiddenDefinition(monitor, sourceColumn);
            String targetHidden = getHiddenDefinition(monitor, targetColumn);
            if (CLAUSE_COMPUTED.equals(sourceHidden) || CLAUSE_COMPUTED.equals(targetHidden)) {
                // Type and nullability follow the expression. The table says that it is unread (holdUnread)
                continue;
            }
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.COLUMN, targetColumn.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourceColumn, targetColumn);
            String sourceType = getTargetType(sourceColumn);
            String targetType = (sameDialect || TYPE_JSON.equalsIgnoreCase(sourceType)) && isMariaDBJson(monitor, targetColumn)
                ? TYPE_JSON : targetColumn.getFullTypeName();
            if (sameDialect) {
                sourceType = getXmlType(sourceType, readHiddenProperty(sourceColumn, PROP_XML_SCHEMA) instanceof String schema ? nameMapper.remap(schema) : null);
                targetType = getXmlType(targetType, readHiddenProperty(targetColumn, PROP_XML_SCHEMA));
            }
            String sourceSchemaType = sameDialect ? getSchemaTypeName(sourceColumn) : null;
            String targetSchemaType = sameDialect ? getSchemaTypeName(targetColumn) : null;
            Object sourceDeclared = sameDialect ? readHiddenProperty(sourceColumn, PROP_DECLARED_TYPE) : null;
            Object targetDeclared = sameDialect ? readHiddenProperty(targetColumn, PROP_DECLARED_TYPE) : null;
            if (sourceDeclared != null && targetDeclared != null) {
                if (!normalizeType(sourceDeclared.toString()).equals(normalizeType(targetDeclared.toString()))) {
                    child.addDifference(SchemaCompareItem.Property.TYPE, sourceDeclared.toString(), targetDeclared.toString());
                }
            } else if (sourceSchemaType == null && targetSchemaType == null) {
                if (!isSameType(sourceType, targetType, sourceColumn)) {
                    child.addDifference(SchemaCompareItem.Property.TYPE,
                        sameDialect ? sourceType : sourceColumn.getFullTypeName() + " → " + sourceType, targetType); //$NON-NLS-1$
                }
            } else if (sourceSchemaType == null || targetSchemaType == null
                || !isSameSchemaType(target.getDataSource(), nameMapper.remap(sourceSchemaType), targetSchemaType)
                || !getModifiers(sourceType).equals(getModifiers(targetType))) {
                // The same text can name types of different schemas: SQL Server names a column's alias type without its schema
                boolean sameText = normalizeType(sourceType).equals(normalizeType(targetType));
                child.addDifference(SchemaCompareItem.Property.TYPE, sameText && sourceSchemaType != null ? sourceSchemaType : sourceType,
                    sameText && targetSchemaType != null ? targetSchemaType : targetType);
            }
            String sourceCollation = sameDialect ? getCollationName(sourceColumn) : null;
            String targetCollation = sameDialect ? getCollationName(targetColumn) : null;
            // A column that becomes text gets the source's collation with its new type
            if (sourceCollation != null && targetCollation != null && !sourceCollation.equalsIgnoreCase(targetCollation)) {
                child.addDifference(SchemaCompareItem.Property.COLLATION, sourceCollation, targetCollation);
            }
            boolean sourceRequired = sourceColumn.isRequired() || !sameDialect && isPrimaryKeyColumn(monitor, sourceColumn);
            boolean targetRequired = targetColumn.isRequired()
                || !sameDialect && isPrimaryKeyColumn(monitor, targetColumn) && !isNullInKey(monitor, targetColumn);
            // MariaDB takes no NOT NULL for a generated column, MySQL does
            boolean comparableNull = !isBetweenMySQLAndMariaDB() || !DBExecUtils.isGeneratedAlways(sourceColumn) || !DBExecUtils.isGeneratedAlways(targetColumn);
            if (sourceRequired != targetRequired && comparableNull && !isNullabilityOfKey(sourceColumn, targetColumn)) {
                child.addDifference(SchemaCompareItem.Property.NULLABLE, nullability(sourceRequired), nullability(targetRequired));
            }
            Generation sourceExpression = sameDialect ? readGeneration(sourceColumn) : null;
            Generation targetExpression = sameDialect ? readGeneration(targetColumn) : null;
            // Oracle has the expression as the default
            String sourceDefault = sourceExpression != null ? null : sourceColumn.getDefaultValue();
            // Between database types, a sequence default and IDENTITY mean the same (auto-generated values), and an
            // expression of the source (now()) can't be written for the target: only literal defaults are compared
            String sourceComputed = sameDialect ? null : readComputedExpression(sourceColumn);
            String targetComputed = sameDialect ? null : readComputedExpression(targetColumn);
            boolean compareDefault = sourceHidden == null && targetHidden == null
                && (sameDialect || !sourceColumn.isAutoGenerated() && !targetColumn.isAutoGenerated()
                && sourceComputed == null && targetComputed == null
                && (normalizeDefault(sourceDefault).isEmpty() || toLiteral(sourceDefault) != null));
            String targetDefault = targetExpression != null ? null : targetColumn.getDefaultValue();
            String sourceText = sourceDefault == null ? null : nameMapper.unqualify(nameMapper.remap(sourceDefault));
            String targetText = targetDefault == null ? null : nameMapper.unqualify(targetDefault);
            if (sameDialect && SchemaScriptGenerator.DIALECT_MYSQL.equals(targetColumn.getDataSource().getSQLDialect().getDialectId())) {
                sourceText = unifyMySQLDefault(sourceText);
                targetText = unifyMySQLDefault(targetText);
            }
            String sourceOnNull = sameDialect ? readDefaultOnNull(monitor, sourceColumn) : null;
            String targetOnNull = sameDialect ? readDefaultOnNull(monitor, targetColumn) : null;
            if (compareDefault && (!Objects.equals(sourceOnNull, targetOnNull)
                || !normalizeDefault(sourceText).equals(normalizeDefault(targetText)))) {
                child.addDifference(SchemaCompareItem.Property.DEFAULT,
                    sourceOnNull == null ? sourceDefault : sourceOnNull + " " + sourceDefault, //$NON-NLS-1$
                    targetOnNull == null ? targetDefault : targetOnNull + " " + targetDefault); //$NON-NLS-1$
            }
            // Another database type has nothing to compare it with. A new column gets a note of it
            String sourceOnUpdate = sameDialect ? readOnUpdate(monitor, sourceColumn) : null;
            String targetOnUpdate = sameDialect ? readOnUpdate(monitor, targetColumn) : null;
            if (!Objects.equals(sourceOnUpdate, targetOnUpdate)) {
                child.addDifference(SchemaCompareItem.Property.ON_UPDATE, sourceOnUpdate, targetOnUpdate);
            }
            if (sameDialect && isInvisible(monitor, sourceColumn) != isInvisible(monitor, targetColumn)) {
                child.addDifference(SchemaCompareItem.Property.VISIBILITY, visibility(sourceColumn), visibility(targetColumn));
            }
            String sourceAttributes = sameDialect ? readAttributes(sourceColumn) : null;
            String targetAttributes = sameDialect ? readAttributes(targetColumn) : null;
            if (!Objects.equals(sourceAttributes, targetAttributes)) {
                child.addDifference(SchemaCompareItem.Property.ATTRIBUTES, sourceAttributes, targetAttributes);
            }
            // A computed column is no identity, though some drivers count it as auto-generated
            String sourceGeneration = sourceComputed == null ? getAutoGenerationText(sourceColumn) : String.valueOf(false);
            String targetGeneration = targetComputed == null ? getAutoGenerationText(targetColumn) : String.valueOf(false);
            if (sourceExpression != null || targetExpression != null) {
                if (sourceExpression == null || targetExpression == null || !isSameGeneration(sourceExpression, targetExpression)) {
                    child.addDifference(SchemaCompareItem.Property.EXPRESSION, sourceExpression == null ? null : sourceExpression.getText(sourceColumn),
                        targetExpression == null ? null : targetExpression.getText(targetColumn));
                }
            } else if (!sourceGeneration.equals(targetGeneration)) {
                child.addDifference(SchemaCompareItem.Property.AUTO_GENERATED, sourceGeneration, targetGeneration);
            }
            compareDescription(child, sourceColumn, targetColumn);
            if (!child.getDifferences().isEmpty()) {
                item.addChild(child);
            }
        }
    }

    /**
     * Compares what a driver reads from the text of the table's definition (the {@link #PROP_TABLE_OPTIONS} and the CHECK
     * constraints). A text the driver can read on one side only is a difference of its own: a virtual table of SQLite, or a
     * text it does not understand.
     */
    private void compareStoredDefinitions(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable
    ) throws DBException {
        Object sourceOptions = readHiddenProperty(sourceTable, PROP_TABLE_OPTIONS);
        Object targetOptions = readHiddenProperty(targetTable, PROP_TABLE_OPTIONS);
        if (sourceOptions == null && targetOptions == null) {
            return;
        }
        if (sourceOptions == null || targetOptions == null) {
            item.addDifference(SchemaCompareItem.Property.DEFINITION, null, null);
            return;
        }
        compareChecks(item, getChecks(sourceTable, targetTable), getChecks(targetTable, sourceTable));
        if (!sourceOptions.equals(targetOptions)) {
            item.addDifference(SchemaCompareItem.Property.OPTIONS, sourceOptions.toString(), targetOptions.toString());
        }
    }

    /**
     * Compares the CHECK constraints of a table, those of its columns with them: SQLite takes either place for the same. The
     * ones of a column that is only on one side go with that column. The names are not compared, as for the keys.
     */
    private void compareChecks(@NotNull SchemaCompareItem item, @NotNull List<String> sourceChecks, @NotNull List<String> targetChecks) {
        for (Iterator<String> checks = sourceChecks.iterator(); checks.hasNext(); ) {
            String normalized = normalizeExpression(nameMapper.unqualify(nameMapper.remap(checks.next())));
            for (int i = 0; i < targetChecks.size(); i++) {
                if (normalizeExpression(nameMapper.unqualify(targetChecks.get(i))).equals(normalized)) {
                    targetChecks.remove(i);
                    checks.remove();
                    break;
                }
            }
        }
        if (!sourceChecks.isEmpty() || !targetChecks.isEmpty()) {
            item.addDifference(SchemaCompareItem.Property.CHECK, String.join(", ", sourceChecks), String.join(", ", targetChecks)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Compares the CHECK constraints of drivers that read them for a whole schema. Different databases, MySQL and MariaDB too,
     * write the same condition in different ways: between them the only difference is that one side has none. Where the script can
     * write them they are items of their own ({@link #compareCheckItems}).
     */
    private void compareCheckConstraints(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable
    ) throws DBException {
        if (!hasCheckConstraints(sourceTable) || !hasCheckConstraints(targetTable)) {
            addProductsWithoutChecks(sourceTable, targetTable);
            return;
        }
        // One that is not in the list may be there all the same (holdUnread)
        if (isChecksHidden(monitor, sourceTable) || isChecksHidden(monitor, targetTable)) {
            return;
        }
        if (isCheckScripted(sourceTable.getDataSource(), targetTable.getDataSource())) {
            compareCheckItems(item, sourceTable, targetTable);
            return;
        }
        List<String> sourceChecks = getSharedChecks(sourceTable, targetTable, readComparedChecks(sourceTable));
        List<String> targetChecks = getSharedChecks(targetTable, sourceTable, readComparedChecks(targetTable));
        boolean sameText = sameDialect
            && SchemaScriptGenerator.isMariaDB(sourceTable.getDataSource()) == SchemaScriptGenerator.isMariaDB(targetTable.getDataSource());
        if (sameText || sourceChecks.isEmpty() != targetChecks.isEmpty()) {
            compareChecks(item, sourceChecks, targetChecks);
        }
    }

    /**
     * Whether the script writes the CHECK constraints of the source: only between two databases of one kind, which MySQL and
     * MariaDB are not, nor SQL Server and one that only its dialect is used for (Sybase ASE).
     */
    static boolean isCheckScripted(@Nullable DBPDataSource source, @Nullable DBPDataSource target) {
        if (source == null || target == null) {
            return false;
        }
        String dialect = source.getSQLDialect().getDialectId();
        return dialect.equals(target.getSQLDialect().getDialectId()) && DIALECTS_OF_SCRIPTED_CHECKS.contains(dialect)
            && SchemaScriptGenerator.isMariaDB(source) == SchemaScriptGenerator.isMariaDB(target)
            && (!SchemaScriptGenerator.DIALECT_SQLSERVER.equals(dialect) || source.getClass() == target.getClass());
    }

    /**
     * CHECK children of a table, matched by the condition, then by the name: a server names one that has none after the table or
     * in its own order, so a different name alone is no difference, as for the keys. The ones that the script can't write stay a
     * difference of the table. An inherited one (PostgreSQL) follows that of the parent table, unless the other table has no
     * parent: the script makes the child a table of its own, and nothing gives it the constraint.
     */
    private void compareCheckItems(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable
    ) throws DBException {
        List<Check> sourceChecks = readComparedChecks(sourceTable);
        List<Check> targetChecks = readComparedChecks(targetTable);
        Map<Check, String> conditions = new IdentityHashMap<>();
        for (Check check : sourceChecks) {
            conditions.put(check, normalizeExpression(nameMapper.unqualify(nameMapper.remap(check.condition()))));
        }
        for (Check check : targetChecks) {
            conditions.put(check, normalizeExpression(nameMapper.unqualify(check.condition())));
        }
        List<Check> sourceLeft = new ArrayList<>();
        List<Check> targetLeft = new ArrayList<>();
        List<Pair<Check>> pairs = match(sourceChecks, targetChecks, List.of(
            check -> conditions.get(check) + '\n' + check.getComparedState(), conditions::get, check -> check.name().toLowerCase(Locale.ROOT)));
        for (Pair<Check> pair : pairs) {
            Check sourceCheck = pair.source();
            Check targetCheck = pair.target();
            boolean sameCondition = sourceCheck != null && targetCheck != null && conditions.get(sourceCheck).equals(conditions.get(targetCheck));
            boolean sourceInherited = sourceCheck != null && sourceCheck.isInherited();
            boolean targetInherited = targetCheck != null && targetCheck.isInherited();
            boolean inherited = sourceInherited || targetInherited;
            if (inherited && (sourceInherited || isInheriting(sourceTable)) && (targetInherited || isInheriting(targetTable))) {
                continue;
            }
            // One of a column and one of the table that only have the same name
            boolean moved = sourceCheck != null && targetCheck != null && isInColumn(monitor, sourceCheck) != isInColumn(monitor, targetCheck);
            if (inherited || moved || sourceCheck != null && sourceCheck.state() == null || targetCheck != null && targetCheck.state() == null) {
                if (!sameCondition) {
                    sourceLeft.addAll(sourceCheck == null ? List.of() : List.of(sourceCheck));
                    targetLeft.addAll(targetCheck == null ? List.of() : List.of(targetCheck));
                }
                continue;
            }
            Check named = Objects.requireNonNull(targetCheck == null ? sourceCheck : targetCheck);
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.CHECK, named.name(),
                targetCheck == null ? SchemaCompareItem.Status.ONLY_IN_SOURCE
                    : sourceCheck == null ? SchemaCompareItem.Status.ONLY_IN_TARGET : SchemaCompareItem.Status.DIFFERENT,
                sourceCheck == null ? null : sourceCheck.constraint(), targetCheck == null ? null : targetCheck.constraint());
            if (sourceCheck != null && targetCheck != null) {
                if (!sameCondition || !Objects.equals(sourceCheck.getComparedState(), targetCheck.getComparedState())) {
                    child.addDifference(SchemaCompareItem.Property.CONDITION, sourceCheck.getText(), targetCheck.getText());
                }
                compareDescription(child, Objects.requireNonNull(sourceCheck.constraint()), Objects.requireNonNull(targetCheck.constraint()));
                if (child.getDifferences().isEmpty()) {
                    continue;
                }
            }
            item.addChild(child);
        }
        List<String> sourceTexts = getSharedChecks(sourceTable, targetTable, sourceLeft);
        List<String> targetTexts = getSharedChecks(targetTable, sourceTable, targetLeft);
        if (!sourceTexts.isEmpty() || !targetTexts.isEmpty()) {
            item.addDifference(SchemaCompareItem.Property.CHECK, String.join(", ", sourceTexts), String.join(", ", targetTexts)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Whether the table can have CHECK constraints that the login doesn't see (SQL Server).
     */
    static boolean isChecksHidden(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return Boolean.TRUE.equals(readHiddenProperty(monitor, table, PROP_CHECKS_HIDDEN));
    }

    /**
     * Whether the driver has the CHECK constraints of the table: a table of another one looks as if it had none.
     */
    private static boolean hasCheckConstraints(@NotNull DBSEntity table) {
        return table instanceof DBSCheckConstraintContainer || table instanceof DBSEntityConstrainable constrainable
            && constrainable.getSupportedConstraints().stream().anyMatch(info -> info.getType() == DBSEntityConstraintType.CHECK);
    }

    /**
     * Notes the products whose CHECK constraints are not read here. Not where both tables have them in their stored definition
     * ({@link #compareStoredDefinitions}), nor where neither can have any: the MySQL driver reads them from every server that has
     * them. Of the other drivers it isn't known whether the server has any.
     */
    private void addProductsWithoutChecks(@NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) {
        if (sameDialect && findHiddenProperty(null, sourceTable, PROP_TABLE_OPTIONS) != null) {
            return;
        }
        List<DBSEntity> tables = List.of(sourceTable, targetTable);
        if (tables.stream().allMatch(table -> !hasCheckConstraints(table)
            && SchemaScriptGenerator.DIALECT_MYSQL.equals(table.getDataSource().getSQLDialect().getDialectId()))) {
            return;
        }
        for (DBSEntity table : tables) {
            if (!hasCheckConstraints(table)) {
                productsWithoutChecks.add(table.getDataSource().getContainer().getDriver().getName());
            }
        }
    }

    @NotNull
    private List<Check> readComparedChecks(@NotNull DBSEntity table) throws DBException {
        List<Check> checks = readCheckConstraints(monitor, table);
        checks.removeIf(Check::isUnread);
        return checks;
    }

    private boolean isInheriting(@NotNull DBSEntity table) throws DBException {
        for (DBSEntityAttribute column : getColumns(monitor, table)) {
            if (column instanceof DBPInheritedObject object && object.isInherited()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The conditions of these CHECK constraints of a table, without those that read a column the other table doesn't have: they go
     * with that column.
     */
    @NotNull
    private List<String> getSharedChecks(
        @NotNull DBSEntity table,
        @NotNull DBSEntity otherTable,
        @NotNull List<Check> checks
    ) throws DBException {
        if (!checks.isEmpty()) {
            Set<String> otherColumns = new HashSet<>();
            for (DBSEntityAttribute column : getColumns(monitor, otherTable)) {
                otherColumns.add(column.getName().toLowerCase(Locale.ROOT));
            }
            for (DBSEntityAttribute column : getColumns(monitor, table)) {
                if (!otherColumns.contains(column.getName().toLowerCase(Locale.ROOT))) {
                    checks.removeIf(check -> check.isColumnUsed(column));
                }
            }
        }
        return checks.stream().map(Check::condition).collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * What a new table or, with a column, a new column doesn't get: the CHECK constraints as a comment shows them.
     *
     * @param scripted the script writes those it can ({@link #isCheckScripted}): only the others are told
     */
    @NotNull
    static List<String> describeChecks(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @Nullable DBSEntityAttribute column,
        boolean scripted
    ) throws DBException {
        List<Check> checks = readCheckConstraints(monitor, table);
        if (scripted) {
            checks.removeIf(Check::isWritable);
        }
        // SQLite has those of a column apart
        checks.addAll(readStoredChecks(monitor, table));
        if (column != null) {
            checks.removeIf(check -> !check.isColumnUsed(column));
            checks.addAll(readStoredChecks(monitor, column));
        } else {
            for (DBSEntityAttribute attribute : getColumns(monitor, table)) {
                checks.addAll(readStoredChecks(monitor, attribute));
            }
        }
        return checks.stream().map(Check::describe).toList();
    }

    /**
     * The CHECK constraints that the script gives a new table ({@link #isCheckScripted}).
     */
    @NotNull
    static List<Check> getWritableChecks(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return readCheckConstraints(monitor, table).stream().filter(Check::isWritable).toList();
    }

    /**
     * The CHECK constraints of a table that somebody wrote, not the ones the database makes for NOT NULL (Oracle) and for the
     * type JSON (MariaDB).
     */
    @NotNull
    private static List<Check> readCheckConstraints(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<DBSEntityConstraint> constraints = readConstraints(monitor, table);
        String dialect = table.getDataSource().getSQLDialect().getDialectId();
        List<Check> checks = new ArrayList<>();
        for (DBSEntityConstraint constraint : constraints) {
            if (constraint.getConstraintType() != DBSEntityConstraintType.CHECK || DBUtils.isHiddenObject(constraint)) {
                continue;
            }
            Check check = readCheck(monitor, constraint);
            if (SchemaScriptGenerator.DIALECT_ORACLE.equals(dialect) && NOT_NULL_CHECK.matcher(check.condition()).matches()
                || JSON_CHECK.matcher(check.condition()).matches() && isJsonCheck(monitor, table, check.condition())) {
                continue;
            }
            checks.add(check);
        }
        return checks;
    }

    /**
     * The table's constraints that are no foreign keys, also the CHECK constraints that the driver has apart (SQL Server).
     */
    @NotNull
    static List<DBSEntityConstraint> readConstraints(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<DBSEntityConstraint> constraints = new ArrayList<>(CommonUtils.safeCollection(table.getConstraints(monitor)));
        if (table instanceof DBSCheckConstraintContainer container) {
            ObjectPropertyDescriptor property = findHiddenProperty(null, table, PROP_SCHEMA_CHECKS);
            if (property == null) {
                constraints.addAll(CommonUtils.safeCollection(container.getCheckConstraints(monitor)));
            } else if (readHiddenValue(monitor, table, property) instanceof Collection<?> checks) {
                checks.forEach(check -> constraints.add((DBSEntityConstraint) check));
            }
        }
        return constraints;
    }

    /**
     * Whether a SQL Server condition has a name of something else than the table's columns: a function or a type. The target may have
     * none or another one of that name.
     */
    private static boolean isOtherObjectUsed(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @NotNull String condition
    ) throws DBException {
        Matcher names = QUALIFIED_NAME.matcher(STANDARD_TEXT.matcher(condition).replaceAll("''")); //$NON-NLS-1$
        while (names.find()) {
            // Not the method of a column: [place].[STIsValid]()
            String name = names.group(1).replace("]]", "]"); //$NON-NLS-1$ //$NON-NLS-2$
            if (getColumns(monitor, table).stream().noneMatch(column -> column.getName().equalsIgnoreCase(name))) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    static Check readCheck(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityConstraint constraint) throws DBException {
        DBPDataSource dataSource = Objects.requireNonNull(constraint.getDataSource());
        String dialect = dataSource.getSQLDialect().getDialectId();
        Object condition = constraint instanceof DBSTableCheckConstraint check ? check.getCheckConstraintDefinition()
            : readProperty(monitor, constraint, CHECK_CONDITION_PROPERTIES);
        String text = condition == null ? "" : condition.toString().strip(); //$NON-NLS-1$
        if (SchemaScriptGenerator.DIALECT_MYSQL.equals(dialect) && !SchemaScriptGenerator.isMariaDB(dataSource)) {
            // Its catalog has the condition with escaped quotes: (`a` <> _utf8mb4\'x\')
            text = ESCAPED.matcher(text).replaceAll(match -> Matcher.quoteReplacement(match.group().substring(1)));
        }
        if (text.isEmpty()) {
            return new Check(constraint, constraint.getName(), text, null);
        }
        if (SchemaScriptGenerator.DIALECT_POSTGRESQL.equals(dialect)) {
            Matcher matcher = POSTGRESQL_CHECK.matcher(text);
            return matcher.matches() ? new Check(constraint, constraint.getName(), matcher.group(1), matcher.group(2).strip())
                : new Check(constraint, constraint.getName(), text, ""); //$NON-NLS-1$
        }
        if (SchemaScriptGenerator.DIALECT_SQLSERVER.equals(dialect)
            // Babelfish has the whole clause of PostgreSQL there
            && (!text.startsWith("(") || isOtherObjectUsed(monitor, constraint.getParentObject(), text))) { //$NON-NLS-1$
            return new Check(constraint, constraint.getName(), text, null);
        }
        ObjectPropertyDescriptor state = findHiddenProperty(null, constraint, PROP_CHECK_STATE);
        return new Check(constraint, constraint.getName(), text, state == null || getCheckColumn(monitor, constraint) != null ? "" //$NON-NLS-1$
            : (String) readHiddenValue(monitor, constraint, state));
    }

    /**
     * The column whose definition has the CHECK (MariaDB). Null for a CHECK of the table, and when it isn't clear which column it
     * is: the server keeps the old name of a renamed column, which another one can have by now.
     */
    @Nullable
    static DBSEntityAttribute getCheckColumn(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityConstraint constraint) throws DBException {
        if (Boolean.TRUE.equals(readHiddenProperty(monitor, constraint, PROP_CHECK_IN_COLUMN))
            && readProperty(monitor, constraint, List.of(PROP_CHECK_CLAUSE)) instanceof String clause
            && isNameUsed(clause, constraint.getName())) {
            for (DBSEntityAttribute column : getColumns(monitor, constraint.getParentObject())) {
                if (column.getName().equalsIgnoreCase(constraint.getName())) {
                    return column;
                }
            }
        }
        return null;
    }

    private static boolean isInColumn(@NotNull DBRProgressMonitor monitor, @NotNull Check check) throws DBException {
        return check.constraint() != null && getCheckColumn(monitor, check.constraint()) != null;
    }

    private static boolean isJsonCheck(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table, @NotNull String clause) throws DBException {
        for (DBSEntityAttribute column : getColumns(monitor, table)) {
            if (isNameUsed(clause, column.getName()) && isMariaDBJson(monitor, column)) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private static List<Check> readStoredChecks(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, object, PROP_CHECK_CONDITIONS);
        return property != null && readHiddenValue(monitor, object, property) instanceof List<?> conditions
            ? conditions.stream().map(condition -> new Check(null, null, condition.toString(), null)).toList() : List.of();
    }

    /**
     * A CHECK constraint.
     *
     * @param constraint null for a condition that the driver has only as a text (SQLite)
     * @param condition  the text of the server, empty if the driver has none
     * @param state      what follows the condition in the declaration, null when the script can't write the constraint
     *                   ({@link #PROP_CHECK_STATE})
     */
    record Check(@Nullable DBSEntityConstraint constraint, @Nullable String name, @NotNull String condition, @Nullable String state) {
        // More than a line of a script can show
        private static final int MAX_CONDITION_LENGTH = 200;
        private static final Pattern LINE_BREAKS = Pattern.compile("\\v\\s*"); //$NON-NLS-1$

        /**
         * Whether the condition has the name of the column outside of a text. It can be the name of something else too: enough to
         * tell which column a constraint belongs to, without the ways in which each database quotes a name.
         */
        boolean isColumnUsed(@NotNull DBSEntityAttribute column) {
            String name = column.getName();
            Pattern text = SchemaScriptGenerator.DIALECT_MYSQL.equals(column.getDataSource().getSQLDialect().getDialectId())
                ? TEXT_IN_CHECK : STANDARD_TEXT;
            String names = text.matcher(condition).replaceAll("''"); //$NON-NLS-1$
            return Stream.of(name, name.replace("\"", "\"\""), name.replace("`", "``"), name.replace("]", "]]")).distinct() //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                .anyMatch(variant -> Pattern.compile("(?<![\\p{L}\\p{N}_$#])" + Pattern.quote(variant) + "(?![\\p{L}\\p{N}_$#])", //$NON-NLS-1$ //$NON-NLS-2$
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(names).find());
        }

        boolean isInherited() {
            return constraint instanceof DBPInheritedObject object && object.isInherited();
        }

        /**
         * Whether the script makes the constraint of a new table: one that comes with the parent table is not made here.
         */
        boolean isWritable() {
            return state != null && !isInherited();
        }

        /**
         * Whether the login doesn't see the condition (SQL Server). Other drivers without a condition have none for any constraint.
         */
        boolean isUnread() {
            return condition.isEmpty() && constraint != null && constraint.getParentObject() instanceof DBSCheckConstraintContainer;
        }

        /**
         * The state without what only says that the server didn't check the rows when it made the constraint (SQL Server).
         */
        @Nullable
        String getComparedState() {
            return state == null ? null : state.replace(CHECK_STATE_WITH_NOCHECK, "").strip(); //$NON-NLS-1$
        }

        @NotNull
        String getText() {
            return CommonUtils.isEmpty(state) ? condition : condition + " " + state; //$NON-NLS-1$
        }

        /**
         * One line, so that no part of it leaves the comment.
         */
        @NotNull
        String describe() {
            String text = LINE_BREAKS.matcher(condition).replaceAll(" "); //$NON-NLS-1$
            if (text.codePointCount(0, text.length()) > MAX_CONDITION_LENGTH) {
                text = text.substring(0, text.offsetByCodePoints(0, MAX_CONDITION_LENGTH)) + "…"; //$NON-NLS-1$
            }
            if (!text.isEmpty() && !text.startsWith("(")) { //$NON-NLS-1$
                text = "(" + text + ")"; //$NON-NLS-1$ //$NON-NLS-2$
            }
            if (!CommonUtils.isEmpty(state)) {
                text += " " + state; //$NON-NLS-1$
            }
            return CommonUtils.isEmpty(name) ? text : (LINE_BREAKS.matcher(name).replaceAll(" ") + " " + text).strip(); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    @NotNull
    private List<String> getChecks(@NotNull DBSEntity table, @NotNull DBSEntity otherTable) throws DBException {
        List<String> checks = new ArrayList<>(readChecks(table));
        Set<String> otherColumns = new HashSet<>();
        for (DBSEntityAttribute column : getColumns(monitor, otherTable)) {
            otherColumns.add(column.getName().toLowerCase(Locale.ROOT));
        }
        for (DBSEntityAttribute column : getColumns(monitor, table)) {
            if (otherColumns.contains(column.getName().toLowerCase(Locale.ROOT))) {
                checks.addAll(readChecks(column));
            }
        }
        return checks;
    }

    @NotNull
    private List<String> readChecks(@NotNull DBSObject object) throws DBException {
        List<String> checks = new ArrayList<>();
        if (readHiddenProperty(object, PROP_CHECK_CONDITIONS) instanceof List<?> conditions) {
            conditions.forEach(condition -> checks.add(condition.toString()));
        }
        return checks;
    }

    /**
     * How the server computes the values of a generated column, or null for another column and for drivers that don't say it.
     */
    @Nullable
    private Generation readGeneration(@NotNull DBSEntityAttribute column) throws DBException {
        String expression = column instanceof DBSAttributeGenerated generated ? generated.getGenerationExpression(monitor) : null;
        return expression == null ? null : new Generation(expression, ((DBSAttributeGenerated) column).isGenerationStored(monitor));
    }

    private boolean isBetweenMySQLAndMariaDB() {
        return sameDialect && SchemaScriptGenerator.isMariaDB(source.getDataSource()) != SchemaScriptGenerator.isMariaDB(target.getDataSource());
    }

    /**
     * MySQL and MariaDB write the same expression in different ways, as they do with a CHECK ({@link #compareCheckConstraints}):
     * between them only the kind is compared.
     */
    private boolean isSameGeneration(@NotNull Generation sourceGeneration, @NotNull Generation targetGeneration) {
        return sourceGeneration.stored == targetGeneration.stored
            && (isBetweenMySQLAndMariaDB()
            || normalizeExpression(nameMapper.unqualify(nameMapper.remap(sourceGeneration.expression)))
            .equals(normalizeExpression(nameMapper.unqualify(targetGeneration.expression))));
    }

    /**
     * The type of a SQL Server xml column with its schema collection, another type as it is.
     */
    @NotNull
    static String getXmlType(@NotNull String type, @Nullable Object xmlSchema) {
        return xmlSchema == null ? type : type + "(" + xmlSchema + ")"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * {@code ON NULL} of an Oracle default, which is replaced with the default when NULL is given too, or null.
     */
    @Nullable
    static String readDefaultOnNull(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return (String) readHiddenProperty(monitor, column, PROP_DEFAULT_ON_NULL);
    }

    /**
     * What a SQL Server column is besides its type, in the words of its declaration, or null.
     */
    @Nullable
    private String readAttributes(@NotNull DBSEntityAttribute column) throws DBException {
        List<String> attributes = new ArrayList<>();
        if (readHiddenProperty(column, PROP_PERIOD_CLAUSE) instanceof String period) {
            attributes.add(period);
        }
        if (Boolean.TRUE.equals(readHiddenProperty(column, PROP_FILESTREAM))) {
            attributes.add(CLAUSE_FILESTREAM);
        }
        if (Boolean.TRUE.equals(readHiddenProperty(column, PROP_COLUMN_SET))) {
            attributes.add(CLAUSE_COLUMN_SET);
        }
        if (Boolean.TRUE.equals(readHiddenProperty(column, PROP_SPARSE))) {
            attributes.add(CLAUSE_SPARSE);
        }
        if (readHiddenProperty(column, PROP_MASKING_FUNCTION) instanceof String function) {
            attributes.add(getMaskClause(function));
        }
        if (readHiddenProperty(column, PROP_ENCRYPTION) instanceof String encryption) {
            attributes.add(encryption);
        }
        if (Boolean.TRUE.equals(readHiddenProperty(column, PROP_ROW_GUID_COL))) {
            attributes.add(CLAUSE_ROW_GUID_COL);
        }
        return attributes.isEmpty() ? null : String.join(" ", attributes); //$NON-NLS-1$
    }

    @NotNull
    static String getMaskClause(@NotNull String function) {
        return "MASKED WITH (FUNCTION = '" + function + "')"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A property of the driver that it may hide, or null when it has none of this name.
     */
    @Nullable
    static Object readHiddenProperty(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object, @NotNull String id) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, object, id);
        return property == null ? null : readHiddenValue(monitor, object, property);
    }

    /**
     * The expression of a generated column, or null for another column. Between database types it is only named, as it is in the
     * source's SQL.
     */
    @Nullable
    private String readComputedExpression(@NotNull DBSEntityAttribute column) throws DBException {
        return column instanceof DBSAttributeGenerated || readHiddenProperty(column, PROP_COMPUTED_DEFINITION) != null
            ? getComputedExpression(monitor, column) : null;
    }

    /**
     * {@link #readComputedExpression} for the script.
     */
    @Nullable
    static String getComputedExpression(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        Object expression = column instanceof DBSAttributeGenerated generated ? generated.getGenerationExpression(monitor)
            : readHiddenProperty(monitor, column, PROP_COMPUTED_DEFINITION);
        return expression instanceof String text && !CommonUtils.isEmptyTrimmed(text) ? text : null;
    }

    /**
     * The collation of a text column, or null (other types, and drivers that don't say it).
     */
    @Nullable
    static String getCollationName(@NotNull DBSEntityAttribute column) {
        return column instanceof DBSAttributeCollation collation && !CommonUtils.isEmpty(collation.getCollationName())
            ? collation.getCollationName() : null;
    }

    /**
     * The type a column of the source gets in the target: the same type in the same database type, else the type the
     * data transfer maps it to.
     */
    @NotNull
    private String getTargetType(@NotNull DBSEntityAttribute sourceColumn) throws DBException {
        if (!sameDialect) {
            return mapType(monitor, target, sourceColumn);
        }
        return isMariaDBJson(monitor, sourceColumn) ? TYPE_JSON : sourceColumn.getFullTypeName();
    }

    /**
     * The type a column gets in another database type: the one the data transfer maps it to, but BIGINT for an identity
     * whose mapped type the target refuses one on ({@link DBStructUtils#getNumberingType}), and for the columns whose foreign keys lead
     * to it, as both sides of a key must have one type.
     */
    @NotNull
    static String mapType(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer target,
        @NotNull DBSEntityAttribute sourceColumn
    ) throws DBException {
        String type = DBStructUtils.mapTargetDataType(target, sourceColumn, true);
        // MySQL takes AUTO_INCREMENT only on a column that a key starts with; without one the column keeps its type
        boolean needsKey = SchemaScriptGenerator.DIALECT_MYSQL.equals(target.getDataSource().getSQLDialect().getDialectId());
        String numberingType = DBStructUtils.getNumberingType(target.getDataSource(), sourceColumn, type);
        return numberingType != null && holdsAutoIncrement(monitor, sourceColumn, needsKey, new HashSet<>()) ? numberingType : type;
    }

    /**
     * Whether an identity of the source that {@link #mapType} makes a BIGINT can hold values that a BIGINT can't.
     */
    static boolean isNarrowedIdentity(@NotNull DBSObjectContainer target, @NotNull DBSEntityAttribute sourceColumn) throws DBException {
        String type = DBStructUtils.mapTargetDataType(target, sourceColumn, true);
        if (DBStructUtils.getNumberingType(target.getDataSource(), sourceColumn, type) == null) {
            return false;
        }
        Matcher digits = WHOLE_DECIMAL.matcher(normalizeType(type));
        return DBStructUtils.isDecimalWithoutPrecision(sourceColumn) || digits.matches() && Integer.parseInt(digits.group(1)) > BIGINT_DIGITS;
    }

    /**
     * @param visited tables can reference each other
     */
    private static boolean holdsAutoIncrement(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityAttribute column,
        boolean needsKey,
        @NotNull Set<DBSEntityAttribute> visited
    ) throws DBException {
        if (!visited.add(column)) {
            return false;
        }
        DBSEntity table = column.getParentObject();
        if (isIdentity(monitor, column) && (!needsKey || startsKey(monitor, table, column.getName()))) {
            return true;
        }
        for (DBSEntityAssociation key : getForeignKeys(monitor, table)) {
            int position = getColumnNames(monitor, key).indexOf(column.getName());
            List<String> referencedNames = getReferencedColumnNames(monitor, key);
            DBSEntity referencedTable = key.getAssociatedEntity();
            if (position < 0 || position >= referencedNames.size() || referencedTable == null) {
                continue;
            }
            try {
                DBSEntityAttribute referenced = DBUtils.findObject(getColumns(monitor, referencedTable), referencedNames.get(position));
                if (referenced != null && holdsAutoIncrement(monitor, referenced, needsKey, visited)) {
                    return true;
                }
            } catch (DBException e) {
                // The column keeps its type: another table that can't be read is no reason to hold this one
                checkRefused(monitor, e, referencedTable);
            }
        }
        return false;
    }

    /**
     * Whether a key starts with the column. Without one MySQL refuses AUTO_INCREMENT (1075), and the script leaves it out.
     */
    private static boolean startsKey(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table, @NotNull String column) throws DBException {
        List<DBSEntityConstraint> keys = new ArrayList<>(getUniqueKeys(monitor, table));
        DBSEntityConstraint primaryKey = getPrimaryKey(monitor, table);
        if (primaryKey != null) {
            keys.add(primaryKey);
        }
        for (DBSEntityConstraint key : keys) {
            if (getColumnNames(monitor, key).indexOf(column) == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a column is what MariaDB makes of the type JSON: a LONGTEXT with a collation and a CHECK of its own. With another
     * CHECK too it is none: a JSON column of the other database would lose that one. On MySQL such a column is no JSON either:
     * it has the type.
     */
    static boolean isMariaDBJson(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        if (!JSON_BASE_TYPE.equalsIgnoreCase(column.getFullTypeName()) || !JSON_COLLATION.equalsIgnoreCase(getCollationName(column))
            || !SchemaScriptGenerator.DIALECT_MYSQL.equals(column.getDataSource().getSQLDialect().getDialectId())
            || !SchemaScriptGenerator.isMariaDB(column.getDataSource())) {
            return false;
        }
        boolean json = false;
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(column.getParentObject().getConstraints(monitor))) {
            if (constraint.getConstraintType() == DBSEntityConstraintType.CHECK
                && readProperty(monitor, constraint, List.of(PROP_CHECK_CLAUSE)) instanceof String clause
                && isNameUsed(clause, column.getName())) {
                if (!JSON_CHECK.matcher(clause).matches()) {
                    return false;
                }
                json = true;
            }
        }
        return json;
    }

    /**
     * Whether a CHECK of MariaDB reads a column. The name of the constraint doesn't tell it: MariaDB keeps the old one
     * when the column is renamed.
     */
    private static boolean isNameUsed(@NotNull String clause, @NotNull String name) {
        String text = TEXT_IN_CHECK.matcher(clause).replaceAll("''"); //$NON-NLS-1$
        // The session's settings decide how the server writes the names
        boolean quoted = text.contains("`") || text.contains("\""); //$NON-NLS-1$ //$NON-NLS-2$
        return NAME_IN_CHECK.matcher(text).results().anyMatch(match ->
            match.group(1) != null ? match.group(1).replace("``", "`").equalsIgnoreCase(name) //$NON-NLS-1$ //$NON-NLS-2$
                : match.group(2) != null ? match.group(2).replace("\"\"", "\"").equalsIgnoreCase(name) //$NON-NLS-1$ //$NON-NLS-2$
                : !quoted && match.group(3).equalsIgnoreCase(name));
    }

    /**
     * The SQL name of a column's type when the type belongs to a schema ({@code sales.phone}, quoted as SQL needs), or null
     * (system types, and types the driver names without a schema). It names the type apart from a type of the same name in
     * another schema, which the column's type text may not do (SQL Server gives an alias type's bare name).
     */
    @Nullable
    static String getSchemaTypeName(@NotNull DBSEntityAttribute column) {
        return column instanceof DBSTypedObjectEx typed ? getSchemaTypeName(column.getDataSource(), typed.getDataType()) : null;
    }

    /**
     * The SQL name of a data type when it belongs to a schema, as {@link #getSchemaTypeName(DBSEntityAttribute)} says it.
     */
    @Nullable
    private static String getSchemaTypeName(@Nullable DBPDataSource dataSource, @Nullable DBSDataType type) {
        if (dataSource == null || !(type instanceof DBPQualifiedObject qualified)) {
            return null;
        }
        String name = qualified.getFullyQualifiedName(DBPEvaluationContext.DDL);
        return name.endsWith(dataSource.getSQLDialect().getStructSeparator() + DBUtils.getQuotedIdentifier(type)) ? name : null;
    }

    /**
     * The types of a schema ({@link #getSchemaTypeName}) that a routine or sequence definition names, as the model knows
     * them: a routine's parameter and return types, a sequence's type ({@link #SEQUENCE_TYPE_PROPERTIES}: its text, a type
     * of a schema written with the schema). Empty for other objects. A type named only in a routine's body (a variable, a
     * cast) is not known here.
     */
    @NotNull
    static Set<String> getDefinitionTypeNames(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        Set<String> names = new LinkedHashSet<>();
        DBPDataSource dataSource = object.getDataSource();
        if (dataSource == null) {
            return names;
        }
        if (object instanceof DBSSequence) {
            addSchemaTypeName(names, dataSource, readProperty(monitor, object, SEQUENCE_TYPE_PROPERTIES));
        } else if (object instanceof DBSProcedure procedure) {
            for (DBSProcedureParameter parameter : CommonUtils.safeCollection(procedure.getParameters(monitor))) {
                addSchemaTypeName(names, dataSource, parameter.getParameterType());
            }
            addSchemaTypeName(names, dataSource, procedure.getReturnType(monitor));
        }
        return names;
    }

    private static void addSchemaTypeName(@NotNull Set<String> names, @NotNull DBPDataSource dataSource, @Nullable Object type) {
        String name = null;
        if (type instanceof DBSDataType dataType) {
            name = getSchemaTypeName(dataSource, dataType);
        } else if (type instanceof DBSTypedObjectEx typed) {
            name = getSchemaTypeName(dataSource, typed.getDataType());
        } else if (type instanceof String text) {
            // The type as the definition writes it: a system type has no schema, a type of a schema is written with it
            SQLDialect dialect = dataSource.getSQLDialect();
            String plain = SQLUtils.stripColumnTypeModifiers(text).trim();
            if (SQLUtils.splitFullIdentifier(plain, dialect.getStructSeparator(), dialect.getIdentifierQuoteStrings()).length > 1) {
                name = plain;
            }
        }
        if (name != null) {
            names.add(name);
        }
    }

    /**
     * Whether two schema type names ({@link #getSchemaTypeName}) name the same type, their quotes aside: a dialect quotes
     * a name that is a keyword it knows, and PostgreSQL adds the names of the types it has read to its keywords, so one
     * connection may write {@code s1."only_src"} where another writes {@code s1.only_src}.
     */
    static boolean isSameSchemaType(@NotNull DBPDataSource dataSource, @Nullable String first, @Nullable String second) {
        if (first == null || second == null) {
            return false;
        }
        SQLDialect dialect = dataSource.getSQLDialect();
        return Arrays.equals(SQLUtils.splitFullIdentifier(first, dialect.getStructSeparator(), dialect.getIdentifierQuoteStrings()),
            SQLUtils.splitFullIdentifier(second, dialect.getStructSeparator(), dialect.getIdentifierQuoteStrings()));
    }

    /**
     * True when two types are the same in the target. Between database types the mapped type may be another name of the
     * target's type (PostgreSQL {@code int} and {@code int4}, {@code serial4} for an int column with a sequence): both
     * names are then looked up in the target's data types and match by JDBC type and data kind with the same modifiers.
     * {@link StoredTypeNames} knows the names that differ in their modifiers too.
     */
    private boolean isSameType(@NotNull String sourceType, @NotNull String targetType, @NotNull DBSEntityAttribute sourceColumn) {
        if (normalizeType(sourceType).equals(normalizeType(targetType))
            || StoredTypeNames.isSame(target.getDataSource().getSQLDialect().getDialectId(), sourceType, targetType, sourceColumn)) {
            return true;
        }
        if (sameDialect || !getModifiers(sourceType).equals(getModifiers(targetType))) {
            return false;
        }
        DBPDataTypeProvider provider = DBUtils.getAdapter(DBPDataTypeProvider.class, target.getDataSource());
        if (provider == null) {
            return false;
        }
        DBSDataType sourceDataType = provider.getLocalDataType(SQLUtils.stripColumnTypeModifiers(sourceType));
        DBSDataType targetDataType = provider.getLocalDataType(SQLUtils.stripColumnTypeModifiers(targetType));
        return sourceDataType != null && targetDataType != null && sourceDataType.getTypeID() == targetDataType.getTypeID()
            && sourceDataType.getDataKind() == targetDataType.getDataKind();
    }

    /**
     * The normalized text in parentheses of a type ({@code (12,2)}), or "".
     */
    @NotNull
    private static String getModifiers(@NotNull String type) {
        String normalized = normalizeType(type);
        int start = normalized.indexOf('(');
        return start < 0 ? "" : normalized.substring(start); //$NON-NLS-1$
    }

    /**
     * The value a column's auto-generation (AUTO_INCREMENT, IDENTITY) is compared by. In the same database type the
     * driver's own property when it says more than yes or no (PostgreSQL identity "Always" / "By Default"), and an
     * identity's first value and step in parentheses where the driver has them (SQL Server {@code true (5, 2)});
     * between types only whether the database generates the values, as the target writes it in its own way.
     */
    @NotNull
    private String getAutoGenerationText(@NotNull DBSEntityAttribute column) throws DBException {
        String text = null;
        if (sameDialect) {
            Object value = readAutoGeneration(monitor, column);
            if (value instanceof DBPNamedObject named) {
                text = named.getName();
            } else if (value != null && !(value instanceof Boolean)) {
                text = value.toString();
            }
        }
        boolean identity = isIdentity(monitor, column);
        if (text == null) {
            text = String.valueOf(identity);
        }
        if (sameDialect && identity) {
            Map<String, Object> options = readAutoGenerationOptions(monitor, column);
            if (!options.isEmpty()) {
                List<String> values = new ArrayList<>();
                for (Object value : options.values()) {
                    values.add(String.valueOf(value));
                }
                text += " (" + String.join(", ", values) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
        }
        return text;
    }

    /**
     * Whether the database generates a column's values as an identity (AUTO_INCREMENT, IDENTITY, a sequence default):
     * {@link DBSEntityAttribute#isAutoGenerated}, unless the driver's own identity property says no. SQL Server counts
     * computed and timestamp columns as auto-generated too, but they are not identities and must not become one.
     */
    static boolean isIdentity(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return column.isAutoGenerated() && !Boolean.FALSE.equals(readAutoGeneration(monitor, column));
    }

    /**
     * The value of the column's auto-generation property (the first of {@link #AUTO_GENERATION_PROPERTIES} its class has),
     * or null if it has none.
     */
    @Nullable
    static Object readAutoGeneration(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return readProperty(monitor, column, AUTO_GENERATION_PROPERTIES);
    }

    /**
     * The values of the column's {@link #AUTO_GENERATION_OPTION_PROPERTIES} its class has, by property id in that order
     * (empty for drivers without them).
     */
    @NotNull
    static Map<String, Object> readAutoGenerationOptions(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column)
        throws DBException {
        Map<String, Object> options = new LinkedHashMap<>();
        for (String id : AUTO_GENERATION_OPTION_PROPERTIES) {
            if (findHiddenProperty(null, column, id) instanceof ObjectPropertyDescriptor property) {
                options.put(id, readHiddenValue(monitor, column, property));
            }
        }
        return options;
    }

    /**
     * The property of the object's class with this id, or null. Read from the annotations because the drivers hide some
     * properties (they are no column of the property views), and a {@link PropertyCollector} leaves hidden properties out of
     * the list it finds properties in.
     *
     * @param source what decides whether the property can be edited, or null if the property is only read
     */
    @Nullable
    static ObjectPropertyDescriptor findHiddenProperty(
        @Nullable DBPPropertySource source,
        @NotNull DBSObject object,
        @NotNull String id
    ) {
        Class<?> objectClass = ObjectAttributeDescriptor.getObjectClass(object);
        for (ObjectPropertyDescriptor property : source == null ? CLASS_PROPERTIES.get(objectClass)
            : ObjectAttributeDescriptor.extractAnnotations(source, objectClass, null, null, false)) {
            if (property.getId().equals(id)) {
                return property;
            }
        }
        return null;
    }

    /**
     * The value of the first of these driver properties the property view shows for the object (as {@link PropertyCollector}
     * chooses them), or null if it shows none.
     *
     * @throws DBException the read failed: null would be taken for a property without a value
     */
    @Nullable
    static Object readProperty(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object, @NotNull List<String> ids)
        throws DBException {
        List<ObjectPropertyDescriptor> properties = CLASS_PROPERTIES.get(ObjectAttributeDescriptor.getObjectClass(object));
        DataSourcePropertyFilter filter = new DataSourcePropertyFilter(object.getDataSource());
        for (String id : ids) {
            for (ObjectPropertyDescriptor property : properties) {
                if (property.getId().equals(id) && !property.isHidden() && filter.select(object, property)
                    && property.isPropertyVisible(object, object)) {
                    return readHiddenValue(monitor, object, property);
                }
            }
        }
        return null;
    }

    /**
     * What a MySQL or MariaDB column gets when another one of the row changes, in the text that both servers take, or null.
     */
    @Nullable
    static String readOnUpdate(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        Matcher matcher = ON_UPDATE.matcher(readMySQLExtraInfo(monitor, column));
        return !matcher.find() ? null
            : CommonUtils.isEmpty(matcher.group(1)) ? "CURRENT_TIMESTAMP" : "CURRENT_TIMESTAMP(" + matcher.group(1) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Whether {@code SELECT *} leaves out a column of MySQL or MariaDB.
     */
    static boolean isInvisible(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return INVISIBLE.matcher(readMySQLExtraInfo(monitor, column)).find();
    }

    @NotNull
    private String visibility(@NotNull DBSEntityAttribute column) throws DBException {
        return isInvisible(monitor, column) ? SchemaScriptGenerator.CLAUSE_INVISIBLE : "VISIBLE"; //$NON-NLS-1$
    }

    @NotNull
    private static String readMySQLExtraInfo(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return SchemaScriptGenerator.DIALECT_MYSQL.equals(column.getDataSource().getSQLDialect().getDialectId())
            && readProperty(monitor, column, List.of(PROP_EXTRA_INFO)) instanceof String extra ? extra : ""; //$NON-NLS-1$
    }

    /**
     * The value of a driver property that is not shown (as {@link #findHiddenProperty} finds it), or null if the object's
     * class has none.
     *
     * @throws DBException the read failed: the objects can't be called the same then
     */
    @Nullable
    private Object readHiddenProperty(@NotNull DBSObject object, @NotNull String id) throws DBException {
        return readHiddenProperty(monitor, object, id);
    }

    /**
     * Whether a table is an internal one of another table (SQLite, Oracle), which the compare leaves out.
     */
    static boolean isShadowTable(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject table) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, table, PROP_SHADOW_TABLE);
        return property != null && Boolean.TRUE.equals(readHiddenValue(monitor, table, property));
    }

    @Nullable
    private static Object readHiddenValue(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject object,
        @NotNull ObjectPropertyDescriptor property
    ) throws DBException {
        try {
            return property.readValue(object, monitor, false);
        } catch (InvocationTargetException | IllegalAccessException e) {
            // The read of a lazy property puts the driver's error into exceptions without a message, one a DBException
            Throwable reason = e;
            while (reason.getCause() != null
                && (reason instanceof InvocationTargetException || reason.getCause() instanceof InvocationTargetException)) {
                reason = reason.getCause();
            }
            throw reason instanceof DBException exception ? exception
                : new DBException("Can't read " + property.getId() + " of " + object.getName(), reason); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    @NotNull
    private static String nullability(boolean required) {
        return required ? "NOT NULL" : "NULL"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A type without spaces and letter case; DECIMAL is NUMERIC (synonyms in the SQL standard and in the databases that
     * have both; the data transfer maps PostgreSQL numeric to SQL Server numeric where the table has decimal). What is in
     * quotes stays as it is: the values of an ENUM or SET and the quoted name of a type are other ones with another space or case.
     */
    @NotNull
    static String normalizeType(@Nullable String type) {
        if (type == null) {
            return ""; //$NON-NLS-1$
        }
        StringBuilder text = new StringBuilder(type.length());
        Matcher quoted = TYPE_QUOTED.matcher(type);
        int end = 0;
        while (quoted.find()) {
            text.append(WHITESPACE.matcher(type.substring(end, quoted.start())).replaceAll("").toLowerCase(Locale.ROOT)) //$NON-NLS-1$
                .append(quoted.group());
            end = quoted.end();
        }
        text.append(WHITESPACE.matcher(type.substring(end)).replaceAll("").toLowerCase(Locale.ROOT)); //$NON-NLS-1$
        String normalized = text.toString();
        return normalized.startsWith("decimal") ? "numeric" + normalized.substring("decimal".length()) : normalized; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * The default as a literal any database reads the same way (a number or a quoted string, without casts, outer
     * parentheses and a national prefix), or null for an expression.
     */
    @Nullable
    static String toLiteral(@NotNull String value) {
        List<String> quoted = new ArrayList<>();
        String text = restoreQuoted(simplifyDefault(value, quoted), quoted);
        return LITERAL.matcher(text).matches() ? text : null;
    }

    /**
     * A default without the parts databases add around the same value: outer parentheses (SQL Server {@code ((0))}),
     * PostgreSQL casts, a national string prefix ({@code N'a'}) and spaces.
     *
     * @param quoted gets what is in quotes. A place of it stays in the result ({@link #restoreQuoted}): nothing in quotes is SQL
     */
    @NotNull
    private static String simplifyDefault(@NotNull String value, @NotNull List<String> quoted) {
        String text = QUOTED.matcher(value).replaceAll(part -> {
            quoted.add(part.group());
            return "\0" + (quoted.size() - 1) + "\0"; //$NON-NLS-1$ //$NON-NLS-2$
        });
        text = CAST.matcher(text).replaceAll(""); //$NON-NLS-1$
        text = WHITESPACE.matcher(text).replaceAll(" ").strip(); //$NON-NLS-1$
        while (text.length() >= 2 && text.charAt(0) == '(' && text.charAt(text.length() - 1) == ')' && isWrapped(text)) {
            text = text.substring(1, text.length() - 1).strip();
        }
        return text.length() > 1 && (text.charAt(0) == 'N' || text.charAt(0) == 'n') && text.charAt(1) == '\0' ? text.substring(1) : text;
    }

    @NotNull
    private static String restoreQuoted(@NotNull String text, @NotNull List<String> quoted) {
        return QUOTED_PLACE.matcher(text).replaceAll(place -> Matcher.quoteReplacement(quoted.get(Integer.parseInt(place.group(1)))));
    }

    @Nullable
    private static String unifyMySQLDefault(@Nullable String value) {
        return value == null ? null : MYSQL_DEFAULT_PART.matcher(value).replaceAll(part -> {
            String text = part.group();
            if (text.charAt(0) == '_') {
                return ""; //$NON-NLS-1$
            }
            if (part.group("bytes") != null) { //$NON-NLS-1$
                return "0x" + part.group("bytes"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            // The server writes a quote in a text as \', which would end it for normalizeDefault
            return text.charAt(0) == '\'' ? Matcher.quoteReplacement(ESCAPED.matcher(text).replaceAll(e -> e.group().equals("\\'") ? "''" : Matcher.quoteReplacement(e.group()))) //$NON-NLS-1$ //$NON-NLS-2$
                : "current_timestamp(" + CommonUtils.notEmpty(part.group("digits")) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        });
    }

    /**
     * A default for comparing: without what databases add ({@link #simplifyDefault}) and the letter case outside quotes.
     */
    @NotNull
    static String normalizeDefault(@Nullable String value) {
        if (value == null) {
            return ""; //$NON-NLS-1$
        }
        List<String> quoted = new ArrayList<>();
        String text = simplifyDefault(value, quoted);
        if (text.equalsIgnoreCase("NULL")) { //$NON-NLS-1$
            return ""; //$NON-NLS-1$
        }
        return restoreQuoted(text.toLowerCase(Locale.ROOT), quoted);
    }

    /**
     * PostgreSQL writes {@code v IN ('a', 'b')} of a varchar as {@code ANY ((ARRAY['a'::character varying, …])::text[])}. Once that
     * text is run, by a restored dump for one, the same condition is {@code ANY (ARRAY[('a'::character varying)::text, …])}.
     */
    @NotNull
    private static String unifyTextList(@NotNull String text) {
        return TEXT_LIST_ITEM.matcher(text).replaceAll("$1") //$NON-NLS-1$
            .replace("((ARRAY[", "(ARRAY[").replace("])::text[])", "])"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * An expression without what only its form has: white space, letter case outside quotes and outer parentheses. The
     * parentheses of a part of it stay, taking them away can change what it means. PostgreSQL's {@code IN} is written in one way
     * ({@link #unifyTextList}).
     */
    @NotNull
    static String normalizeExpression(@Nullable String text) {
        StringBuilder normalized = new StringBuilder();
        // The same text with a quote in place of all characters in quotes: a parenthesis there is none
        StringBuilder mask = new StringBuilder();
        char quote = 0;
        boolean space = false;
        for (char c : unifyTextList(CommonUtils.notEmpty(text)).toCharArray()) {
            if (quote != 0) {
                normalized.append(c);
                mask.append('"');
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (Character.isWhitespace(c)) {
                space = true;
                continue;
            }
            if (space && !normalized.isEmpty() && isWordCharacter(c) && isWordCharacter(mask.charAt(mask.length() - 1))) {
                normalized.append(' ');
                mask.append(' ');
            }
            space = false;
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                quote = c == '[' ? ']' : c;
                normalized.append(c);
                mask.append('"');
            } else {
                normalized.append(Character.toLowerCase(c));
                mask.append(c);
            }
        }
        int start = 0;
        int end = mask.length();
        while (end - start >= 2 && mask.charAt(start) == '(' && mask.charAt(end - 1) == ')' && isWrapped(mask.substring(start, end))) {
            start++;
            end--;
        }
        return normalized.substring(start, end);
    }

    private static boolean isWordCharacter(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /**
     * True when the first parenthesis closes at the last character (not "(a) + (b)").
     */
    static boolean isWrapped(@NotNull String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0 && i < text.length() - 1) {
                    return false;
                }
            }
        }
        return depth == 0;
    }

    @Nullable
    static DBSEntityConstraint getPrimaryKey(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
            if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && constraint instanceof DBSEntityReferrer
                && !DBUtils.isHiddenObject(constraint)) {
                return constraint;
            }
        }
        return null;
    }

    /**
     * Whether the column is one of its table's primary key. Other databases than SQLite have such a column NOT NULL only,
     * so it is NOT NULL for them, whatever SQLite says about it.
     */
    static boolean isPrimaryKeyColumn(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return getColumnNames(monitor, getPrimaryKey(monitor, column.getParentObject())).contains(column.getName());
    }

    /**
     * Whether the nullability of two columns differs only by the primary key of an Oracle table, so that it goes away with the
     * difference of the key: Oracle refuses to change the column itself to what the change of the key makes it
     * (ORA-01451). A column that the source has in its key only gets its NOT NULL with that key.
     */
    private boolean isNullabilityOfKey(@NotNull DBSEntityAttribute sourceColumn, @NotNull DBSEntityAttribute targetColumn) throws DBException {
        if (!SchemaScriptGenerator.DIALECT_ORACLE.equals(targetColumn.getDataSource().getSQLDialect().getDialectId())) {
            return false;
        }
        return targetColumn.isRequired() ? isRequiredByKey(monitor, targetColumn)
            : isRequiredByKey(monitor, sourceColumn) && !isPrimaryKeyColumn(monitor, targetColumn);
    }

    /**
     * Whether a column of Oracle is NOT NULL only because it is in the primary key. Oracle lists such a column like one that is
     * NOT NULL by itself, but only the latter has a CHECK constraint for it, and only that one stays NOT NULL without the key.
     */
    static boolean isRequiredByKey(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        return column.isRequired() && SchemaScriptGenerator.DIALECT_ORACLE.equals(column.getDataSource().getSQLDialect().getDialectId())
            && isPrimaryKeyColumn(monitor, column) && getNotNullCheck(monitor, column, false) == null;
    }

    /**
     * The constraint that makes a column of Oracle NOT NULL. Oracle keeps it as a CHECK, also one that is disabled: the column
     * takes NULL then, but gets no other NOT NULL (ORA-01442).
     *
     * @param disabled the one that is disabled, else the one that is enforced
     */
    @Nullable
    static DBSEntityConstraint getNotNullCheck(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityAttribute column,
        boolean disabled
    ) throws DBException {
        String condition = "\"" + column.getName() + "\" IS NOT NULL"; //$NON-NLS-1$ //$NON-NLS-2$
        for (DBSEntityConstraint constraint : readConstraints(monitor, column.getParentObject())) {
            if (constraint.getConstraintType() == DBSEntityConstraintType.CHECK) {
                Check check = readCheck(monitor, constraint);
                if (check.condition().equals(condition) && (check.state() != null && check.state().contains(CHECK_DISABLED)) == disabled) {
                    return constraint;
                }
            }
        }
        return null;
    }

    /**
     * Whether a column of the primary key takes NULL. SQLite allows it in a key with an index of its own; the key that is
     * the rowid (INTEGER PRIMARY KEY) has none and never holds NULL, though SQLite lists both as nullable.
     */
    static boolean isNullInKey(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        if (column.isRequired() || !(column.getParentObject() instanceof DBSTable table)) {
            return false;
        }
        List<String> keyColumns = getColumnNames(monitor, getPrimaryKey(monitor, table));
        if (keyColumns.contains(column.getName())) {
            for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                if (isKeyIndex(index) && getColumnNames(monitor, index).equals(keyColumns)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Column names of a key, in key order.
     */
    @NotNull
    static List<String> getColumnNames(@NotNull DBRProgressMonitor monitor, @Nullable DBSEntityConstraint key) throws DBException {
        List<String> names = new ArrayList<>();
        if (key instanceof DBSEntityReferrer referrer) {
            for (DBSEntityAttributeRef reference : CommonUtils.safeCollection(referrer.getAttributeReferences(monitor))) {
                DBSEntityAttribute attribute = reference.getAttribute();
                names.add(attribute != null ? attribute.getName() : reference instanceof DBSObject object ? object.getName() : "?"); //$NON-NLS-1$
            }
        }
        return names;
    }

    /**
     * The columns a foreign key references, in its column order: each column's own referenced column, or the referenced
     * key's columns when the driver doesn't say them per column. Not the referenced key's columns as a rule: MySQL and
     * MariaDB let a foreign key reference the first columns of a key or of any index, and the driver's referenced key is
     * then a key that holds the column ({@code c1(a) → p1(a)} gets {@code p1}'s primary key {@code (a, b)}); PostgreSQL
     * lets it reference a key's columns in another order.
     */
    @NotNull
    static List<String> getReferencedColumnNames(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAssociation key) throws DBException {
        List<String> names = new ArrayList<>();
        if (key instanceof DBSEntityReferrer referrer) {
            for (DBSEntityAttributeRef reference : CommonUtils.safeCollection(referrer.getAttributeReferences(monitor))) {
                if (!(reference instanceof DBSTableForeignKeyColumn column) || column.getReferencedColumn() == null) {
                    return getColumnNames(monitor, key.getReferencedConstraint());
                }
                names.add(column.getReferencedColumn().getName());
            }
        }
        return names;
    }

    /**
     * A key's columns in key order as the compare shows them: a descending one with " DESC" where the model knows the
     * direction (the column reference says it, {@link DBSTableIndexOrdering}: a SQL Server key's columns are its index's).
     */
    @NotNull
    private List<String> getKeyColumns(@NotNull DBSEntityConstraint key) throws DBException {
        List<String> columns = new ArrayList<>();
        if (key instanceof DBSEntityReferrer referrer) {
            for (DBSEntityAttributeRef reference : CommonUtils.safeCollection(referrer.getAttributeReferences(monitor))) {
                DBSEntityAttribute attribute = reference.getAttribute();
                String name = attribute != null ? attribute.getName() : reference instanceof DBSObject object ? object.getName() : "?"; //$NON-NLS-1$
                columns.add(reference instanceof DBSTableIndexOrdering ordering && !ordering.isAscending() ? name + " DESC" : name); //$NON-NLS-1$
            }
        }
        return columns;
    }

    /**
     * The index the database keeps for a key ({@link DBSTableConstraint#getKeyIndex}: SQL Server), or null.
     */
    @Nullable
    static DBSTableIndex getKeyIndex(@Nullable DBSEntityConstraint key) {
        return key instanceof DBSTableConstraint constraint ? constraint.getKeyIndex() : null;
    }

    /**
     * Whether the two keys' indexes differ in clustering, where the model knows both ({@link #getKeyIndex}): a key differs
     * when one is clustered and the other isn't, as a table index does.
     */
    private static void compareKeyClustering(
        @NotNull SchemaCompareItem child,
        @NotNull DBSEntityConstraint sourceKey,
        @NotNull DBSEntityConstraint targetKey
    ) {
        DBSTableIndex sourceIndex = getKeyIndex(sourceKey);
        DBSTableIndex targetIndex = getKeyIndex(targetKey);
        if (sourceIndex != null && targetIndex != null && isClustered(sourceIndex) != isClustered(targetIndex)) {
            child.addDifference(SchemaCompareItem.Property.TYPE, getIndexTypeName(sourceIndex), getIndexTypeName(targetIndex));
        }
    }

    /**
     * Compares the options that the driver lists for both objects (SQL Server: {@code DATA_COMPRESSION = PAGE}).
     */
    private void compareOptions(
        @NotNull SchemaCompareItem item,
        @Nullable DBSObject sourceObject,
        @Nullable DBSObject targetObject,
        @NotNull String property
    ) throws DBException {
        if (sameDialect && sourceObject != null && targetObject != null
            && readHiddenProperty(sourceObject, property) instanceof List<?> sourceOptions
            && readHiddenProperty(targetObject, property) instanceof List<?> targetOptions && !sourceOptions.equals(targetOptions)) {
            item.addDifference(SchemaCompareItem.Property.OPTIONS, toOptionsText(sourceOptions), toOptionsText(targetOptions));
        }
    }

    /**
     * Whether a table's difference is that of its heap's options, not of its system versioning: a heap has these two only.
     */
    static boolean isHeapOptions(@NotNull SchemaCompareItem.Difference difference) {
        return difference.property() == SchemaCompareItem.Property.OPTIONS && Stream.of(difference.sourceValue(), difference.targetValue())
            .anyMatch(value -> value != null && (value.startsWith("DATA_COMPRESSION") || value.startsWith("XML_COMPRESSION"))); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    static String toOptionsText(@NotNull List<?> options) {
        return options.stream().map(String::valueOf).collect(Collectors.joining(", ")); //$NON-NLS-1$
    }

    private void comparePrimaryKeys(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        DBSEntityConstraint sourceKey = getPrimaryKey(monitor, sourceTable);
        DBSEntityConstraint targetKey = getPrimaryKey(monitor, targetTable);
        if (sourceKey == null && targetKey == null) {
            return;
        }
        if (targetKey == null) {
            item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.PRIMARY_KEY, sourceKey.getName(), SchemaCompareItem.Status.ONLY_IN_SOURCE, sourceKey, null));
        } else if (sourceKey == null) {
            item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.PRIMARY_KEY, targetKey.getName(), SchemaCompareItem.Status.ONLY_IN_TARGET, null, targetKey));
        } else {
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.PRIMARY_KEY, targetKey.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourceKey, targetKey);
            compareKeyClustering(child, sourceKey, targetKey);
            compareOptions(child, getKeyIndex(sourceKey), getKeyIndex(targetKey), PROP_INDEX_OPTIONS);
            String sourceColumns = String.join(", ", getKeyColumns(sourceKey)); //$NON-NLS-1$
            String targetColumns = String.join(", ", getKeyColumns(targetKey)); //$NON-NLS-1$
            if (!sourceColumns.equalsIgnoreCase(targetColumns)) {
                child.addDifference(SchemaCompareItem.Property.COLUMNS, sourceColumns, targetColumns);
            }
            compareDescription(child, sourceKey, targetKey);
            if (!child.getDifferences().isEmpty()) {
                item.addChild(child);
            }
        }
    }

    /**
     * Whether the database made the index for a key of its table and its driver doesn't list it by the key's name (SQLite
     * {@code sqlite_autoindex_…}).
     */
    static boolean isKeyIndex(@NotNull DBSTableIndex index) {
        return index instanceof GenericTableIndex genericIndex && genericIndex.getDataSource().getMetaModel().isKeyIndex(genericIndex);
    }

    /**
     * The table's UNIQUE constraints. A driver that lists a unique index among the constraints (the index object itself)
     * leaves it to the indexes, which compare it already. The indexes the database made for unique keys ({@link #isKeyIndex})
     * are keys: SQLite's driver lists its UNIQUE constraints as those indexes only. The primary key's index is the one with
     * its columns.
     */
    @NotNull
    static List<DBSEntityConstraint> getUniqueKeys(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table
    ) throws DBException {
        List<DBSEntityConstraint> keys = new ArrayList<>();
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
            if (constraint.getConstraintType() == DBSEntityConstraintType.UNIQUE_KEY && constraint instanceof DBSEntityReferrer
                && !(constraint instanceof DBSTableIndex) && !DBUtils.isHiddenObject(constraint)) {
                keys.add(constraint);
            }
        }
        if (table instanceof DBSTable rdbTable) {
            List<String> primaryColumns = getColumnNames(monitor, getPrimaryKey(monitor, table));
            for (DBSTableIndex index : CommonUtils.safeCollection(rdbTable.getIndexes(monitor))) {
                if (isKeyIndex(index) && !getColumnNames(monitor, index).equals(primaryColumns)) {
                    keys.add(index);
                }
            }
        }
        return keys;
    }

    /**
     * The key's columns in order, lower case: unique keys with the same columns match whatever their names (databases
     * name an unnamed key themselves: MySQL after the first column, PostgreSQL {@code <table>_<columns>_key}, SQL Server
     * {@code UQ__…}, Oracle {@code SYS_C…}).
     */
    @NotNull
    private String getKeySignature(@NotNull DBSEntityConstraint key) throws DBException {
        return String.join(",", getColumnNames(monitor, key)).toLowerCase(Locale.ROOT); //$NON-NLS-1$
    }

    /**
     * Unique key children of a table. Returns the MySQL keys without a pair that can be a unique index on the other side
     * ({@link #getUniqueKeyIndex}): they are left to {@link #compareIndexes}.
     */
    @NotNull
    private List<DBSEntityConstraint> compareUniqueKeys(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable
    ) throws DBException {
        List<DBSEntityConstraint> indexKeys = new ArrayList<>();
        List<DBSEntityConstraint> sourceKeys = getUniqueKeys(monitor, sourceTable);
        List<DBSEntityConstraint> targetKeys = getUniqueKeys(monitor, targetTable);
        Map<DBSEntityConstraint, String> signatures = new IdentityHashMap<>();
        for (List<DBSEntityConstraint> keys : List.of(sourceKeys, targetKeys)) {
            for (DBSEntityConstraint key : keys) {
                signatures.put(key, getKeySignature(key));
            }
        }
        List<Pair<DBSEntityConstraint>> pairs = match(sourceKeys, targetKeys,
            List.of(signatures::get, k -> k.getName().toLowerCase(Locale.ROOT)));
        for (Pair<DBSEntityConstraint> pair : pairs) {
            DBSEntityConstraint sourceKey = pair.source();
            DBSEntityConstraint targetKey = pair.target();
            if (sourceKey == null || targetKey == null) {
                DBSEntityConstraint key = Objects.requireNonNull(sourceKey == null ? targetKey : sourceKey);
                if (getUniqueKeyIndex(key, sourceKey == null ? sourceTable : targetTable) != null) {
                    indexKeys.add(key);
                    continue;
                }
            }
            if (targetKey == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.UNIQUE_KEY, Objects.requireNonNull(sourceKey).getName(),
                    SchemaCompareItem.Status.ONLY_IN_SOURCE, sourceKey, null));
                continue;
            }
            if (sourceKey == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.UNIQUE_KEY, targetKey.getName(),
                    SchemaCompareItem.Status.ONLY_IN_TARGET, null, targetKey));
                continue;
            }
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.UNIQUE_KEY, targetKey.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourceKey, targetKey);
            compareKeyClustering(child, sourceKey, targetKey);
            compareOptions(child, getKeyIndex(sourceKey), getKeyIndex(targetKey), PROP_INDEX_OPTIONS);
            // Matched by the columns, the directions may differ; matched by the name, the columns differ
            String sourceColumns = String.join(", ", getKeyColumns(sourceKey)); //$NON-NLS-1$
            String targetColumns = String.join(", ", getKeyColumns(targetKey)); //$NON-NLS-1$
            if (!sourceColumns.equalsIgnoreCase(targetColumns)) {
                child.addDifference(SchemaCompareItem.Property.COLUMNS, sourceColumns, targetColumns);
            }
            compareDescription(child, sourceKey, targetKey);
            if (!child.getDifferences().isEmpty()) {
                item.addChild(child);
            }
        }
        return indexKeys;
    }

    private static boolean isMySQL(@NotNull DBSObject object) {
        return object.getDataSource() != null
            && SchemaScriptGenerator.DIALECT_MYSQL.equals(object.getDataSource().getSQLDialect().getDialectId());
    }

    /**
     * The index of a MySQL or MariaDB unique key, when the other side is another database: there the same can be a unique
     * index, which these servers don't tell from a key. Null for other keys.
     */
    @Nullable
    private DBSTableIndex getUniqueKeyIndex(@NotNull DBSEntityConstraint key, @NotNull DBSEntity otherTable) throws DBException {
        if (!isMySQL(key) || isMySQL(otherTable) || !(otherTable instanceof DBSTable) || !(key.getParentObject() instanceof DBSTable table)) {
            return null;
        }
        for (DBSTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
            if (index.isUnique() && index.getName().equals(key.getName())) {
                return index;
            }
        }
        return null;
    }

    /**
     * Whether a foreign key refers to the columns of the key.
     */
    private boolean isReferenced(@NotNull DBSEntityConstraint key) throws DBException {
        String columns = getKeySignature(key);
        for (DBSEntityAssociation reference : CommonUtils.safeCollection(Objects.requireNonNull(key.getParentObject()).getReferences(monitor))) {
            if (reference.getReferencedConstraint() == key
                || String.join(",", getReferencedColumnNames(monitor, reference)).equalsIgnoreCase(columns)) { //$NON-NLS-1$
                return true;
            }
        }
        return false;
    }

    @NotNull
    static List<DBSEntityAssociation> getForeignKeys(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<DBSEntityAssociation> keys = new ArrayList<>();
        for (DBSEntityAssociation association : CommonUtils.safeCollection(table.getAssociations(monitor))) {
            if (association.getConstraintType() == DBSEntityConstraintType.FOREIGN_KEY && association instanceof DBSEntityReferrer
                && !DBUtils.isHiddenObject(association)) {
                keys.add(association);
            }
        }
        return keys;
    }

    /**
     * "columns → referenced table (referenced columns)", lower case: foreign keys with the same definition match
     * whatever their names. The referenced columns are the foreign key's own ({@link #getReferencedColumnNames}).
     */
    @NotNull
    private String getForeignKeySignature(@NotNull DBSEntityAssociation key) throws DBException {
        DBSEntity referenced = key.getAssociatedEntity();
        return (String.join(",", getColumnNames(monitor, key)) + "->" + (referenced == null ? "?" : referenced.getName()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            + "(" + String.join(",", getReferencedColumnNames(monitor, key)) + ")").toLowerCase(Locale.ROOT); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private void compareForeignKeys(@NotNull SchemaCompareItem item, @NotNull DBSEntity sourceTable, @NotNull DBSEntity targetTable) throws DBException {
        List<DBSEntityAssociation> sourceKeys = getForeignKeys(monitor, sourceTable);
        List<DBSEntityAssociation> targetKeys = getForeignKeys(monitor, targetTable);
        Map<DBSEntityAssociation, String> signatures = new IdentityHashMap<>();
        for (List<DBSEntityAssociation> keys : List.of(sourceKeys, targetKeys)) {
            for (DBSEntityAssociation key : keys) {
                signatures.put(key, getForeignKeySignature(key));
            }
        }
        List<Pair<DBSEntityAssociation>> pairs = match(sourceKeys, targetKeys,
            List.of(signatures::get, k -> k.getName().toLowerCase(Locale.ROOT)));
        // A key without a pair may be one of the other side's that wasn't read, under another name
        boolean sourceUnread = false;
        boolean targetUnread = false;
        for (Pair<DBSEntityAssociation> pair : pairs) {
            sourceUnread |= pair.target() == null && isUnread(Objects.requireNonNull(pair.source()));
            targetUnread |= pair.source() == null && isUnread(Objects.requireNonNull(pair.target()));
        }
        for (Pair<DBSEntityAssociation> pair : pairs) {
            DBSEntityAssociation sourceKey = pair.source();
            DBSEntityAssociation targetKey = pair.target();
            if (sourceKey == null && isToFilteredTable(targetSide, Objects.requireNonNull(targetKey))) {
                // The source's key may not have been read, as its table is hidden there: the target keeps its own
                filtered++;
                continue;
            }
            if (targetKey == null) {
                SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.FOREIGN_KEY, Objects.requireNonNull(sourceKey).getName(),
                    SchemaCompareItem.Status.ONLY_IN_SOURCE, sourceKey, null);
                if (targetUnread || isUnread(sourceKey)) {
                    child.setUnread();
                }
                item.addChild(child);
                continue;
            }
            if (sourceKey == null) {
                SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.FOREIGN_KEY, targetKey.getName(),
                    SchemaCompareItem.Status.ONLY_IN_TARGET, null, targetKey);
                if (sourceUnread || isUnread(targetKey)) {
                    child.setUnread();
                }
                item.addChild(child);
                continue;
            }
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.FOREIGN_KEY, targetKey.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourceKey, targetKey);
            String sourceSignature = signatures.get(sourceKey);
            String targetSignature = signatures.get(targetKey);
            if ((isUnread(sourceKey) || isUnread(targetKey))
                && !isToFilteredTable(sourceSide, sourceKey) && !isToFilteredTable(targetSide, targetKey)) {
                child.addDifference(SchemaCompareItem.Property.REFERENCE, sourceSignature, targetSignature);
                child.setUnread();
                item.addChild(child);
                continue;
            }
            if (!sourceSignature.equals(targetSignature)
                && !isToFilteredTable(sourceSide, sourceKey) && !isToFilteredTable(targetSide, targetKey)) {
                child.addDifference(SchemaCompareItem.Property.REFERENCE, sourceSignature, targetSignature);
            }
            if (sourceKey instanceof DBSTableForeignKey sourceFk && targetKey instanceof DBSTableForeignKey targetFk) {
                compareRule(child, SchemaCompareItem.Property.DELETE_RULE, sourceFk.getDeleteRule(), targetFk.getDeleteRule(),
                    getTargetRule(targetFk.getDataSource(), sourceFk, true));
                compareRule(child, SchemaCompareItem.Property.UPDATE_RULE, sourceFk.getUpdateRule(), targetFk.getUpdateRule(),
                    getTargetRule(targetFk.getDataSource(), sourceFk, false));
            }
            compareDescription(child, sourceKey, targetKey);
            if (!child.getDifferences().isEmpty()) {
                item.addChild(child);
            }
        }
    }

    /**
     * Whether the model has the key without the table it references: a table of another schema that is newer than the list read
     * there, or that the user has no right to see.
     */
    private static boolean isUnread(@NotNull DBSEntityAssociation key) {
        return key.getAssociatedEntity() == null;
    }

    /**
     * Whether the key refers to a table that isn't compared. A driver that leaves the hidden tables out of the model reads such
     * a key without its table.
     */
    private boolean isToFilteredTable(@NotNull SchemaCompareSide side, @NotNull DBSEntityAssociation key) {
        DBSEntity referenced = key.getAssociatedEntity();
        return referenced == null ? side.isFiltered(SchemaCompareItem.Kind.TABLE) : filteredTables.contains(referenced);
    }

    /**
     * The rule a foreign key like the source's gets in the target. In the same database type it is the source's. Another one
     * may not have it, or refuse it for this key, and then does nothing on its own (NO ACTION): it refuses to delete or change
     * a referenced row, which loses no data.
     * <ul>
     *     <li>Oracle has ON DELETE CASCADE and SET NULL only, and no ON UPDATE.</li>
     *     <li>SQL Server has no RESTRICT, and takes no rule for a table that references itself (1785).</li>
     *     <li>MySQL and MariaDB take SET DEFAULT, but InnoDB refuses the change of the referenced row then.</li>
     * </ul>
     */
    @Nullable
    static DBSForeignKeyModifyRule getTargetRule(@Nullable DBPDataSource target, @NotNull DBSTableForeignKey sourceKey, boolean onDelete) {
        DBSForeignKeyModifyRule rule = onDelete ? sourceKey.getDeleteRule() : sourceKey.getUpdateRule();
        DBPDataSource source = sourceKey.getDataSource();
        if (rule == null || source == null || target == null || source.getClass() == target.getClass()) {
            return rule;
        }
        String id = ruleId(rule);
        boolean noAction = id.equals(ruleId(DBSForeignKeyModifyRule.NO_ACTION));
        boolean taken = switch (target.getSQLDialect().getDialectId()) {
            case "oracle" -> onDelete && (id.equals(DBSForeignKeyModifyRule.CASCADE.getId()) //$NON-NLS-1$
                || id.equals(DBSForeignKeyModifyRule.SET_NULL.getId()));
            case "sqlserver" -> !noAction && sourceKey.getAssociatedEntity() != sourceKey.getParentObject(); //$NON-NLS-1$
            case "mysql" -> !id.equals(DBSForeignKeyModifyRule.SET_DEFAULT.getId()); //$NON-NLS-1$
            default -> true;
        };
        return taken ? rule : DBSForeignKeyModifyRule.NO_ACTION;
    }

    /**
     * Whether two rules do the same ({@link #ruleId}).
     */
    static boolean isSameRule(@Nullable DBSForeignKeyModifyRule rule, @Nullable DBSForeignKeyModifyRule other) {
        return ruleId(rule).equals(ruleId(other));
    }

    private static void compareRule(
        @NotNull SchemaCompareItem item,
        @NotNull SchemaCompareItem.Property property,
        @Nullable DBSForeignKeyModifyRule sourceRule,
        @Nullable DBSForeignKeyModifyRule targetRule,
        @Nullable DBSForeignKeyModifyRule takenRule
    ) {
        // A rule the target can't have would be listed at every compare
        if (!isSameRule(sourceRule, targetRule) && !isSameRule(takenRule, targetRule)) {
            item.addDifference(property, sourceRule == null ? null : sourceRule.getName(), targetRule == null ? null : targetRule.getName());
        }
    }

    /**
     * RESTRICT and NO ACTION behave the same unless checks are deferred; databases report either one.
     */
    @NotNull
    private static String ruleId(@Nullable DBSForeignKeyModifyRule rule) {
        if (rule == null || "UNKNOWN".equals(rule.getId()) || "RESTRICT".equals(rule.getId())) { //$NON-NLS-1$ //$NON-NLS-2$
            return "NO_ACTION"; //$NON-NLS-1$
        }
        return rule.getId();
    }

    /**
     * The table's indexes without those of its primary key and unique constraints (they are created with the key), whether
     * they have the key's name or one of the database's ({@link #isKeyIndex}, {@link #getConstraintIndexNames}).
     *
     * @param sameDialect also without those the database made for foreign keys. Another database gets them: it may make none
     */
    @NotNull
    static List<DBSTableIndex> getIndexes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @NotNull DBSTable rdbTable,
        boolean sameDialect
    ) throws DBException {
        Set<String> madeNames = getConstraintIndexNames(monitor, table);
        Set<String> constraintNames = new HashSet<>();
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
            if (!(constraint instanceof DBSTableIndex)) {
                constraintNames.add(constraint.getName().toLowerCase(Locale.ROOT));
            }
        }
        List<DBSTableIndex> indexes = new ArrayList<>();
        Collection<? extends DBSTableIndex> all = rdbTable.getIndexes(monitor);
        for (DBSTableIndex index : CommonUtils.safeCollection(all)) {
            if (!index.isPrimary() && !DBUtils.isHiddenObject(index) && !constraintNames.contains(index.getName().toLowerCase(Locale.ROOT))
                && !isKeyIndex(index) && !(madeNames.contains(index.getName()) && (sameDialect || index.isUnique()))) {
                indexes.add(index);
            }
        }
        return indexes;
    }

    /**
     * The indexes that the database made for constraints and names in its own way (H2 {@code PRIMARY_KEY_5}).
     */
    @NotNull
    private static Set<String> getConstraintIndexNames(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return table instanceof GenericTableBase genericTable
            ? genericTable.getDataSource().getMetaModel().getConstraintIndexNames(monitor, genericTable) : Set.of();
    }

    /**
     * The indexes a view makes apart from its definition ({@link DBSView#getViewIndexes}), without hidden ones; empty for
     * other objects and views.
     */
    @NotNull
    static List<DBSTableIndex> getViewIndexes(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject view) throws DBException {
        List<DBSTableIndex> indexes = new ArrayList<>();
        if (view instanceof DBSView dbsView) {
            for (DBSTableIndex index : dbsView.getViewIndexes(monitor)) {
                if (!DBUtils.isHiddenObject(index)) {
                    indexes.add(index);
                }
            }
        }
        return indexes;
    }

    /**
     * Index columns in order, a descending one with " DESC".
     */
    @NotNull
    static List<String> getIndexColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        List<String> columns = new ArrayList<>();
        for (DBSTableIndexColumn column : CommonUtils.safeCollection(index.getAttributeReferences(monitor))) {
            DBSEntityAttribute attribute = column.getAttribute();
            // No name: a column that could not be read
            String name = attribute != null ? attribute.getName() : CommonUtils.toString(column.getName(), "?"); //$NON-NLS-1$
            columns.add(column.isAscending() ? name : name + " DESC"); //$NON-NLS-1$
        }
        return columns;
    }

    /**
     * The columns the index stores without being its keys (SQL Server, PostgreSQL {@code INCLUDE}). None for an index of
     * included columns alone (a SQL Server columnstore index): they are what it indexes.
     */
    @NotNull
    static List<DBSTableIndexColumn> getIncludedColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        Collection<? extends DBSTableIndexColumn> columns = CommonUtils.safeCollection(index.getAttributeReferences(monitor));
        List<DBSTableIndexColumn> included = new ArrayList<>();
        ObjectPropertyDescriptor property = columns.isEmpty() ? null
            : findHiddenProperty(null, columns.iterator().next(), PROP_INDEX_COLUMN_INCLUDED);
        if (property != null) {
            for (DBSTableIndexColumn column : columns) {
                if (Boolean.TRUE.equals(readHiddenValue(monitor, column, property))) {
                    included.add(column);
                }
            }
        }
        return included.size() == columns.size() ? List.of() : included;
    }

    /**
     * Whether the database's indexes can have included columns ({@link #getIncludedColumns}).
     */
    static boolean hasIncludedColumns(@NotNull DBPDataSource dataSource) {
        return switch (dataSource.getSQLDialect().getDialectId()) {
            case "sqlserver" -> true; //$NON-NLS-1$
            case "postgresql" -> dataSource.getInfo().getDatabaseVersion().getMajor() >= 11; //$NON-NLS-1$
            default -> false;
        };
    }

    /**
     * What an index loses, or why the database refuses, when it is dropped and made again from its definition
     * ({@link #PROP_INDEX_REMAKE_OBSTACLES}: SQL Server). Empty when nothing.
     */
    @NotNull
    static List<String> getRemakeObstacles(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, index, PROP_INDEX_REMAKE_OBSTACLES);
        return property != null && readHiddenValue(monitor, index, property) instanceof List<?> obstacles
            ? obstacles.stream().map(String::valueOf).toList() : List.of();
    }

    /**
     * What can keep the database from changing a column, by kind, with the names of what uses it
     * ({@link #PROP_COLUMN_ALTER_OBSTACLES}: SQL Server). Empty when nothing.
     */
    @NotNull
    @SuppressWarnings("unchecked")
    static Map<String, List<String>> getAlterObstacles(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, column, PROP_COLUMN_ALTER_OBSTACLES);
        return property != null && readHiddenValue(monitor, column, property) instanceof Map<?, ?> obstacles
            ? (Map<String, List<String>>) obstacles : Map.of();
    }

    /**
     * The condition of a partial index ({@link #PROP_INDEX_CONDITION}), null for an index of all rows.
     */
    @Nullable
    static String getIndexCondition(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, index, PROP_INDEX_CONDITION);
        return property == null ? null : toCondition(readHiddenValue(monitor, index, property));
    }

    @Nullable
    private static String toCondition(@Nullable Object value) {
        return value == null || CommonUtils.isEmptyTrimmed(value.toString()) ? null : value.toString();
    }

    /**
     * Whether the index has an expression that is not among its columns in the model (SQLite).
     */
    static boolean hasUnknownParts(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        ObjectPropertyDescriptor property = findHiddenProperty(null, index, PROP_INDEX_PARTS);
        return property != null && readHiddenValue(monitor, index, property) instanceof List<?> parts
            && parts.size() != getIndexColumns(monitor, index).size();
    }

    /**
     * The columns of an index as they are shown: with its expressions and collations if {@link #usesIndexParts}, and the
     * included columns apart. Between database types these count only when the target's indexes can have them.
     */
    @NotNull
    private List<String> getIndexParts(@NotNull DBSTableIndex index) throws DBException {
        if (usesIndexParts(index) && readHiddenProperty(index, PROP_INDEX_PARTS) instanceof List<?> parts) {
            return parts.stream().map(String::valueOf).toList();
        }
        List<String> columns = getIndexColumns(monitor, index);
        List<DBSTableIndexColumn> includedColumns = getIncludedColumns(monitor, index);
        if (includedColumns.isEmpty()) {
            return columns;
        }
        List<String> keys = new ArrayList<>();
        List<String> included = new ArrayList<>();
        int i = 0;
        for (DBSTableIndexColumn column : CommonUtils.safeCollection(index.getAttributeReferences(monitor))) {
            (includedColumns.contains(column) ? included : keys).add(columns.get(i++));
        }
        if (sameDialect || hasIncludedColumns(target.getDataSource())) {
            keys.add("INCLUDE (" + String.join(", ", included) + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        return keys;
    }

    /**
     * Whether the driver has the index's expressions and collations apart from its columns and they are to be used. Between
     * database types only when the model lacks an expression, as the other side names no collations.
     */
    private boolean usesIndexParts(@NotNull DBSTableIndex index) throws DBException {
        return readHiddenProperty(index, PROP_INDEX_PARTS) instanceof List<?> parts
            && (sameDialect || parts.size() != getIndexColumns(monitor, index).size());
    }

    /**
     * The columns of an index as they are compared: names in lower case, expressions without their formatting. An expression
     * is marked, as a column can have the name {@code a - b}.
     */
    @NotNull
    private String getIndexKey(@NotNull DBSTableIndex index) throws DBException {
        List<String> parts = getIndexParts(index);
        List<?> expressions = usesIndexParts(index) && readHiddenProperty(index, PROP_INDEX_EXPRESSIONS) instanceof List<?> list ? list : List.of();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            boolean expression = i < expressions.size() && Boolean.TRUE.equals(expressions.get(i));
            keys.add(expression ? "\0" + normalizeExpression(parts.get(i)) : parts.get(i).toLowerCase(Locale.ROOT)); //$NON-NLS-1$
        }
        return String.join(", ", keys); //$NON-NLS-1$
    }

    @NotNull
    private String getIndexSignature(@NotNull DBSTableIndex index, boolean source) throws DBException {
        String signature = (index.isUnique() ? "unique:" : "") + getIndexKey(index); //$NON-NLS-1$ //$NON-NLS-2$
        String condition = sameDialect ? getComparedCondition(index, source) : null;
        return condition == null ? signature : signature + " where " + condition; //$NON-NLS-1$
    }

    /**
     * The condition of an index without its formatting and with the target's names, null for an index of all rows.
     */
    @Nullable
    private String getComparedCondition(@NotNull DBSTableIndex index, boolean source) throws DBException {
        String condition = toCondition(readHiddenProperty(index, PROP_INDEX_CONDITION));
        return condition == null ? null : normalizeExpression(nameMapper.unqualify(source ? nameMapper.remap(condition) : condition));
    }

    /**
     * Compares the conditions of two indexes. Between database types only whether there is one: each writes its own text.
     */
    private void compareConditions(
        @NotNull SchemaCompareItem child,
        @NotNull DBSTableIndex sourceIndex,
        @NotNull DBSTableIndex targetIndex
    ) throws DBException {
        String sourceCondition = getComparedCondition(sourceIndex, true);
        String targetCondition = getComparedCondition(targetIndex, false);
        if (sameDialect ? !Objects.equals(sourceCondition, targetCondition) : (sourceCondition == null) != (targetCondition == null)) {
            child.addDifference(SchemaCompareItem.Property.CONDITION,
                toCondition(readHiddenProperty(sourceIndex, PROP_INDEX_CONDITION)), toCondition(readHiddenProperty(targetIndex, PROP_INDEX_CONDITION)));
        }
    }

    private void compareIndexes(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable,
        @NotNull DBSTable sourceRdb,
        @NotNull DBSTable targetRdb,
        @NotNull List<DBSEntityConstraint> indexKeys
    ) throws DBException {
        List<DBSTableIndex> sourceIndexes = getIndexes(monitor, sourceTable, sourceRdb, sameDialect);
        List<DBSTableIndex> targetIndexes = getIndexes(monitor, targetTable, targetRdb, sameDialect);
        if (!indexKeys.isEmpty()) {
            pairIndexKeys(item, sourceTable, targetTable, sourceIndexes, targetIndexes, indexKeys);
        }
        Map<DBSTableIndex, String> signatures = new IdentityHashMap<>();
        for (DBSTableIndex index : sourceIndexes) {
            signatures.put(index, getIndexSignature(index, true));
        }
        for (DBSTableIndex index : targetIndexes) {
            signatures.put(index, getIndexSignature(index, false));
        }
        // Names that H2 made up can be exchanged between the indexes of a table: those are paired by the columns first
        List<Function<DBSTableIndex, String>> keys = new ArrayList<>(List.of(i -> isMadeName(i, i.getName()) ? signatures.get(i) : i.getName(),
            i -> i.getName().toLowerCase(Locale.ROOT)));
        if (indexNames != null) {
            // Before the columns: a changed index is still found, and two with the same columns keep their own
            Map<DBSTableIndex, List<String>> madeNames = new IdentityHashMap<>();
            sourceIndexes.forEach(index -> madeNames.put(index, indexNames.getMadeNames(sourceTable, index)));
            for (int i = 0; i < SchemaIndexNames.MADE_NAMES; i++) {
                int position = i;
                keys.add(index -> madeNames.containsKey(index) ? madeNames.get(index).get(position) : index.getName());
            }
        }
        keys.add(signatures::get);
        Set<String> madeInTarget = new HashSet<>(getConstraintIndexNames(monitor, targetTable));
        if (!sameDialect && isMySQL(targetTable)) {
            List<DBSTableIndex> onlyInTarget = new ArrayList<>();
            for (Pair<DBSTableIndex> pair : match(sourceIndexes, targetIndexes, keys)) {
                if (pair.source() == null) {
                    onlyInTarget.add(pair.target());
                }
            }
            madeInTarget.addAll(getForeignKeyIndexNames(item, targetTable, targetRdb, onlyInTarget));
        }
        compareIndexes(item, sourceIndexes, targetIndexes, madeInTarget, keys, false);
    }

    /**
     * Whether the name of a constraint or an index is one that H2 makes up. Its catalog doesn't tell, so a name of that form that
     * somebody chose counts too.
     */
    static boolean isMadeName(@NotNull DBSObject object, @NotNull String name) {
        return object.getDataSource() != null && SchemaScriptGenerator.DIALECT_H2.equals(object.getDataSource().getSQLDialect().getDialectId())
            && H2_MADE_NAME.matcher(name).matches();
    }

    /**
     * Compares MySQL's unique keys ({@link #getUniqueKeyIndex}) with the unique indexes of the other side. The same columns:
     * the same, nothing to show. The same name and other columns: one index item, as with two items the script would make the
     * new one before it drops the old one. A key that a foreign key refers to is never remade that way. The other keys are
     * unique key items of one side.
     */
    private void pairIndexKeys(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable,
        @NotNull List<DBSTableIndex> sourceIndexes,
        @NotNull List<DBSTableIndex> targetIndexes,
        @NotNull List<DBSEntityConstraint> indexKeys
    ) throws DBException {
        boolean keysInSource = isMySQL(sourceTable);
        DBSEntity otherTable = keysInSource ? targetTable : sourceTable;
        List<DBSTableIndex> otherIndexes = keysInSource ? targetIndexes : sourceIndexes;
        // Oracle's foreign keys refer to keys only (ORA-02270)
        boolean keyNeeded = keysInSource && otherTable.getDataSource() != null
            && SchemaScriptGenerator.DIALECT_ORACLE.equals(otherTable.getDataSource().getSQLDialect().getDialectId());
        Map<String, DBSTableIndex> plainIndexes = new HashMap<>();
        for (DBSTableIndex index : otherIndexes) {
            if (index.isUnique() && getIndexCondition(monitor, index) == null && getIncludedColumns(monitor, index).isEmpty()) {
                plainIndexes.putIfAbsent(getIndexSignature(index, !keysInSource), index);
            }
        }
        List<DBSEntityConstraint> unpaired = new ArrayList<>();
        for (DBSEntityConstraint key : indexKeys) {
            DBSTableIndex same = keyNeeded && isReferenced(key) ? null
                : plainIndexes.remove(getIndexSignature(Objects.requireNonNull(getUniqueKeyIndex(key, otherTable)), keysInSource));
            if (same == null) {
                unpaired.add(key);
            } else {
                otherIndexes.remove(same);
            }
        }
        for (DBSEntityConstraint key : unpaired) {
            if (otherIndexes.stream().anyMatch(index -> index.getName().equalsIgnoreCase(key.getName())) && !isReferenced(key)) {
                (keysInSource ? sourceIndexes : targetIndexes).add(getUniqueKeyIndex(key, otherTable));
            } else {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.UNIQUE_KEY, key.getName(),
                    keysInSource ? SchemaCompareItem.Status.ONLY_IN_SOURCE : SchemaCompareItem.Status.ONLY_IN_TARGET,
                    keysInSource ? key : null, keysInSource ? null : key));
            }
        }
    }

    /**
     * The indexes only in a MySQL target that its foreign keys need: the server makes such an index for a foreign key whose
     * columns no other index begins with, and refuses to drop it (1553). One that the user made can't be told from it.
     */
    @NotNull
    private Set<String> getForeignKeyIndexNames(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity targetTable,
        @NotNull DBSTable targetRdb,
        @NotNull List<DBSTableIndex> onlyInTarget
    ) throws DBException {
        List<List<String>> foreignKeys = new ArrayList<>();
        for (DBSEntityAssociation key : getForeignKeys(monitor, targetTable)) {
            if (item.getChildren().stream().noneMatch(c -> c.getStatus() == SchemaCompareItem.Status.ONLY_IN_TARGET && c.getTarget() == key)) {
                foreignKeys.add(getColumnNames(monitor, key));
            }
        }
        Set<String> names = new HashSet<>();
        // An index that is shown may be dropped, so it doesn't count for the next one
        Map<DBSTableIndex, List<String>> staying = new IdentityHashMap<>();
        for (DBSTableIndex index : CommonUtils.safeCollection(targetRdb.getIndexes(monitor))) {
            if (!index.isUnique() || !onlyInTarget.contains(index)) {
                staying.put(index, getColumnNames(monitor, index));
            }
        }
        // The server's own index has the foreign key's columns only, so the longer ones are shown first
        List<DBSTableIndex> indexes = new ArrayList<>(staying.keySet());
        indexes.retainAll(onlyInTarget);
        indexes.sort(Comparator.<DBSTableIndex>comparingInt(index -> staying.get(index).size()).reversed().thenComparing(DBSObject::getName));
        for (DBSTableIndex index : indexes) {
            List<String> columns = Objects.requireNonNull(staying.remove(index));
            if (foreignKeys.stream().anyMatch(key -> SchemaScriptGenerator.isPrefix(key, columns)
                && staying.values().stream().noneMatch(other -> SchemaScriptGenerator.isPrefix(key, other)))) {
                names.add(index.getName());
                staying.put(index, columns);
            }
        }
        return names;
    }

    /**
     * Index children of a table or view: indexes paired by the keys, then their uniqueness, clustering, columns and order, and
     * with {@code compareType} their whole kind (a view's indexes, where the clustered one carries the others). A table's
     * indexes compare the clustering only: the other kinds a driver reports (SQL Server XML, spatial, columnstore) are in the
     * index definition, which the script writes from the source.
     */
    private void compareIndexes(
        @NotNull SchemaCompareItem item,
        @NotNull List<DBSTableIndex> sourceIndexes,
        @NotNull List<DBSTableIndex> targetIndexes,
        @NotNull Set<String> madeInTarget,
        @NotNull List<Function<DBSTableIndex, String>> keys,
        boolean compareType
    ) throws DBException {
        List<Pair<DBSTableIndex>> pairs = match(sourceIndexes, targetIndexes, keys);
        for (Pair<DBSTableIndex> pair : pairs) {
            DBSTableIndex sourceIndex = pair.source();
            DBSTableIndex targetIndex = pair.target();
            if (targetIndex == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.INDEX, Objects.requireNonNull(sourceIndex).getName(),
                    SchemaCompareItem.Status.ONLY_IN_SOURCE, sourceIndex, null));
                continue;
            }
            if (sourceIndex == null) {
                if (madeInTarget.contains(targetIndex.getName())) {
                    // The one of a foreign key. It goes with the key
                    continue;
                }
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.INDEX, targetIndex.getName(),
                    SchemaCompareItem.Status.ONLY_IN_TARGET, null, targetIndex));
                continue;
            }
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.INDEX, targetIndex.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourceIndex, targetIndex);
            if (sourceIndex.isUnique() != targetIndex.isUnique()) {
                child.addDifference(SchemaCompareItem.Property.UNIQUE, String.valueOf(sourceIndex.isUnique()), String.valueOf(targetIndex.isUnique()));
            }
            if (compareType ? !Objects.equals(getIndexTypeId(sourceIndex), getIndexTypeId(targetIndex))
                : isClustered(sourceIndex) != isClustered(targetIndex)) {
                child.addDifference(SchemaCompareItem.Property.TYPE, getIndexTypeName(sourceIndex), getIndexTypeName(targetIndex));
            }
            String sourceColumns = String.join(", ", getIndexParts(sourceIndex)); //$NON-NLS-1$
            String targetColumns = String.join(", ", getIndexParts(targetIndex)); //$NON-NLS-1$
            if (!getIndexKey(sourceIndex).equals(getIndexKey(targetIndex))) {
                child.addDifference(SchemaCompareItem.Property.COLUMNS, sourceColumns, targetColumns);
            }
            compareConditions(child, sourceIndex, targetIndex);
            compareOptions(child, sourceIndex, targetIndex, PROP_INDEX_OPTIONS);
            compareDescription(child, sourceIndex, targetIndex);
            if (!child.getDifferences().isEmpty()) {
                item.addChild(child);
            }
        }
    }

    /**
     * Whether the index is the table's or view's clustered index (SQL Server; others report no clustering).
     */
    static boolean isClustered(@NotNull DBSTableIndex index) {
        return index.getIndexType() != null && DBSIndexType.CLUSTERED.getId().equals(index.getIndexType().getId());
    }

    @Nullable
    private static String getIndexTypeId(@NotNull DBSTableIndex index) {
        return index.getIndexType() == null ? null : index.getIndexType().getId();
    }

    @Nullable
    private static String getIndexTypeName(@NotNull DBSTableIndex index) {
        return index.getIndexType() == null ? null : index.getIndexType().getName();
    }

    private void compareTriggers(@NotNull SchemaCompareItem item, @NotNull DBSTable sourceTable, @NotNull DBSTable targetTable) throws DBException {
        List<DBSTrigger> sourceTriggers = getTriggers(monitor, sourceTable);
        List<DBSTrigger> targetTriggers = getTriggers(monitor, targetTable);
        List<Pair<DBSTrigger>> pairs = match(sourceTriggers, targetTriggers, List.of(DBSObject::getName, t -> t.getName().toLowerCase(Locale.ROOT)));
        for (Pair<DBSTrigger> pair : pairs) {
            DBSTrigger sourceTrigger = pair.source();
            DBSTrigger targetTrigger = pair.target();
            if (targetTrigger == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.TRIGGER, Objects.requireNonNull(sourceTrigger).getName(),
                    SchemaCompareItem.Status.ONLY_IN_SOURCE, sourceTrigger, null));
            } else if (sourceTrigger == null) {
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.TRIGGER, targetTrigger.getName(),
                    SchemaCompareItem.Status.ONLY_IN_TARGET, null, targetTrigger));
            } else {
                SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.TRIGGER, targetTrigger.getName(),
                    SchemaCompareItem.Status.DIFFERENT, sourceTrigger, targetTrigger);
                try {
                    compareDefinition(child, sourceTrigger, targetTrigger);
                } catch (DBException e) {
                    checkRefused(e);
                    child.setUnread(getReason(e));
                }
                if (!child.getDifferences().isEmpty()) {
                    item.addChild(child);
                }
            }
        }
    }

    /**
     * Row security of the source's table, and its policies by their names. Where the target's driver reads none, only that it is on
     * in the source. An error, also of a policy that is read in part, leaves the whole table alone.
     */
    private void compareRowSecurity(
        @NotNull SchemaCompareItem item,
        @NotNull DBSEntity sourceTable,
        @NotNull DBSEntity targetTable
    ) throws DBException {
        List<String> sourceClauses = RowSecurity.readClauses(monitor, sourceTable);
        if (sourceClauses == null) {
            return;
        }
        List<String> targetClauses = RowSecurity.readClauses(monitor, targetTable);
        if (targetClauses == null ? sourceClauses.contains(RowSecurity.ENABLE) : !sourceClauses.equals(targetClauses)) {
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.ROW_SECURITY, targetTable.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourceTable, targetTable);
            child.addDifference(SchemaCompareItem.Property.OPTIONS, String.join(", ", sourceClauses), //$NON-NLS-1$
                targetClauses == null ? null : String.join(", ", targetClauses)); //$NON-NLS-1$
            // What takes protection away is left to the user, as a DROP is. FORCE protects nothing without ENABLE: where the target has
            // it alone, the source's ENABLE only adds protection
            child.setSelected(targetClauses == null || sourceClauses.containsAll(targetClauses)
                || sourceClauses.contains(RowSecurity.ENABLE) && !targetClauses.contains(RowSecurity.ENABLE));
            item.addChild(child);
        }
        if (targetClauses == null) {
            return;
        }
        for (Pair<RowSecurity.Policy> pair : match(RowSecurity.readPolicies(monitor, sourceTable), RowSecurity.readPolicies(monitor, targetTable),
            List.of(RowSecurity.Policy::getName))) {
            RowSecurity.Policy sourcePolicy = pair.source();
            RowSecurity.Policy targetPolicy = pair.target();
            if (sourcePolicy == null || targetPolicy == null) {
                RowSecurity.Policy policy = Objects.requireNonNull(sourcePolicy == null ? targetPolicy : sourcePolicy);
                item.addChild(new SchemaCompareItem(SchemaCompareItem.Kind.POLICY, policy.getName(),
                    sourcePolicy == null ? SchemaCompareItem.Status.ONLY_IN_TARGET : SchemaCompareItem.Status.ONLY_IN_SOURCE,
                    sourcePolicy == null ? null : policy.object(), sourcePolicy == null ? policy.object() : null));
                continue;
            }
            SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.POLICY, targetPolicy.getName(),
                SchemaCompareItem.Status.DIFFERENT, sourcePolicy.object(), targetPolicy.object());
            if (!sourcePolicy.getHead().equals(targetPolicy.getHead())) {
                child.addDifference(SchemaCompareItem.Property.OPTIONS, sourcePolicy.getHead(), targetPolicy.getHead());
            }
            if (!isSamePolicyCondition(sourcePolicy.using(), targetPolicy.using())
                || !isSamePolicyCondition(sourcePolicy.check(), targetPolicy.check())) {
                child.addDifference(SchemaCompareItem.Property.CONDITION, sourcePolicy.getConditions(), targetPolicy.getConditions());
            }
            if (!child.getDifferences().isEmpty()) {
                item.addChild(child);
            }
        }
    }

    /**
     * The security policies of SQL Server and Oracle by what they do: two schemas of one database can't have policies of one name. The
     * script never changes them, so the item only brings a comment and is selected also where the target has more.
     */
    private void compareSecurityPolicies(@NotNull SchemaCompareItem item, @NotNull DBSObject sourceObject, @NotNull DBSObject targetObject) {
        List<SQLSecurityPolicies.Policy> sources = sourcePolicies.getPolicies(sourceObject);
        List<SQLSecurityPolicies.Policy> targets = targetPolicies.getPolicies(targetObject);
        if (sameDialect ? !sourcePolicies.complete() || !targetPolicies.complete() || normalizePolicies(sources, true).equals(normalizePolicies(targets, false))
            : sources.stream().noneMatch(SQLSecurityPolicies.Policy::enabled)) {
            return;
        }
        SchemaCompareItem child = new SchemaCompareItem(SchemaCompareItem.Kind.ROW_SECURITY, targetObject.getName(),
            SchemaCompareItem.Status.DIFFERENT, sourceObject, targetObject);
        child.addDifference(SchemaCompareItem.Property.OPTIONS, describePolicies(sources), describePolicies(targets));
        item.addChild(child);
    }

    @NotNull
    private List<String> normalizePolicies(@NotNull List<SQLSecurityPolicies.Policy> policies, boolean ofSource) {
        return policies.stream().map(policy -> policy.enabled() + " " //$NON-NLS-1$
            + normalizeExpression(nameMapper.unqualify(ofSource ? nameMapper.remap(policy.text()) : policy.text()))).sorted().toList();
    }

    /**
     * @return null for none
     */
    @Nullable
    static String describePolicies(@NotNull List<SQLSecurityPolicies.Policy> policies) {
        return policies.isEmpty() ? null : policies.stream().map(policy -> policy.name() + (policy.enabled() ? "" : " (OFF)") + ": " + policy.text()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            .collect(Collectors.joining("; ")); //$NON-NLS-1$
    }

    private boolean isSamePolicyCondition(@NotNull String source, @NotNull String target) {
        return normalizeExpression(nameMapper.unqualify(nameMapper.remap(source))).equals(normalizeExpression(nameMapper.unqualify(target)));
    }

    @NotNull
    static List<DBSTrigger> getTriggers(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table) throws DBException {
        List<DBSTrigger> triggers = new ArrayList<>();
        for (DBSTrigger trigger : CommonUtils.safeCollection(table.getTriggers(monitor))) {
            if (!isHidden(trigger)) {
                triggers.add(trigger);
            }
        }
        return triggers;
    }
}
