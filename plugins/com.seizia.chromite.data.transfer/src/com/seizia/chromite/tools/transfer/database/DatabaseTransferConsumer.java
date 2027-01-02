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
package com.seizia.chromite.tools.transfer.database;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeBindingCustom;
import com.seizia.chromite.model.data.DBDBitStringValueHandler;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDContentValueHandler;
import com.seizia.chromite.model.data.DBDCopiedValueHandler;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDInsertReplaceMethod;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDNumberTextHandler;
import com.seizia.chromite.model.data.DBDSessionZone;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.resultset.WholeNumberColumns;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.impl.data.DBDValueError;
import com.seizia.chromite.model.impl.data.DateTimeCustomValueHandler;
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.impl.data.RefusedValue;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.struct.AbstractAttribute;
import com.seizia.chromite.model.meta.DBSerializable;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.DBNModel;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLDialectInsertReplaceMethod;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSManipulationType;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.jobs.IdleTransactionMonitor;
import com.seizia.chromite.runtime.ui.DBPPlatformUI;
import com.seizia.chromite.tools.transfer.*;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.registry.DataTransferEventProcessorDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferRegistry;
import com.seizia.chromite.tools.transfer.stream.importer.BinaryTextFormat;
import com.seizia.chromite.tools.transfer.stream.model.StreamDataSource;
import com.seizia.chromite.utils.ContentUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;
import org.locationtech.jts.geom.Geometry;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Stream transfer consumer
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 대상 테이블을 비우기(TRUNCATE) 전에 그 열 메타데이터를 읽어 둠. 비우기는 넣기 트랜잭션 안에서 테이블을 잠그고
 *   (SQL Server Sch-M), 넣기({@code JDBCTable.insertData})가 다른 세션(메타데이터 문맥)으로 열을 다시 읽으면 그 잠금을 기다리며 멈췄다
 *   (같은 스키마에 새 테이블을 만들면 열 캐시가 비워짐) (docs/chromite/swing-data-transfer.md "고급 옵션")
 * - 2026-11-08 Chromite: 넣기 트랜잭션을 조용히 끝내지 않음(사용자 규칙 "트랜잭션 안전"). 취소·실패로 닫을 때 커밋하지 않은 비우기·행을
 *   롤백하면 무엇을 되돌렸는지 알리고(롤백하지 못하면 오류로 알림), 새 연결을 열지 않아 연결의 세션에서 넣을 때는 그 세션에 이미 열린
 *   트랜잭션을 커밋 / 롤백 / 취소로 먼저 묻는다(넣기의 커밋·롤백이 그 트랜잭션까지 끝내기 때문). 닫기가 불리지 않던 경로는
 *   {@code DBDDataReceiver.startFetchWorkflow}에서 고침 (docs/chromite/swing-data-transfer.md "취소·실패 때 넣기 트랜잭션")
 * - 2026-11-08 Chromite: 넣기가 실패한 뒤 다시 시도·자동 복구는 실패한 행부터 다시 넣고(복구가 롤백했으면 그 실행이 넣은 행부터),
 *   건너뛰기는 실패한 행만 버림({@code ExecuteBatchImpl}). 전에는 한 행씩 넣기에서 실패한 행이 조용히 빠졌다. 사용자가 취소해 넣던 문장이
 *   취소된 것은 오류로 묻지 않고 취소로 끝냄 (docs/chromite/swing-data-transfer.md "한 행씩 넣기의 다시 시도와 복구", "넣는 중 취소")
 * - 2026-11-09 Chromite: 수동 커밋 넣기는 실행마다 저장점을 두고, 실패하면 그 저장점으로 되돌린 뒤에 묻는다. 오류가 트랜잭션 전체를
 *   끝내는 DB(PostgreSQL은 중단, SQL Server 트리거 오류·교착 상태는 롤백)에서 건너뛰기가 그 전에 넣은 행을 조용히 잃었다(커밋이 롤백이
 *   됨). 저장점으로 되돌릴 수 없으면(트랜잭션이 이미 끝남) 커밋하지 않은 앞 행이 있을 때 넣기를 멈추고 어떤 행인지 알린다. 건너뛴 뒤
 *   남은 행은 곧바로 넣는다(마지막 실행에서 건너뛰면 남은 행이 버려졌다). 넣기가 멈추면(중지, 위의 멈춤) 읽기를 닫을 때의 마지막
 *   넣기({@link #fetchEnd})를 하지 않는다: 멈춘 행을 다시 실행해 같은 질문을 또 하고, 성공하면 멈춘 넣기를 커밋했다
 *   (docs/chromite/swing-data-transfer.md "오류가 트랜잭션을 끝내는 DB의 건너뛰기")
 * - 2026-11-12 Chromite: 결과를 모르는 문장은 다시 보내지 않음(사용자 결정, 앱 변경 #75). 트랜잭션 없이(자동 커밋) 넣다가 연결이 끊기거나
 *   여러 행을 싣는 문장(JDBC 일괄 처리, 여러 행 INSERT)이 실패하면 그 행의 일부가 이미 커밋돼 있을 수 있는데, 자동 복구와 다시 시도가
 *   그 행을 처음부터 다시 넣어 키가 없는 테이블에 조용히 두 번 들어갔다. 이제 자동 커밋 넣기는 자동 복구를 하지 않고, 결과를 모르는 행이
 *   있으면 묻지 않고 그 테이블의 넣기를 멈추며 확실히 쓴 행 수와 결과를 모르는 원본 행 범위를 알린다. 커밋·대량 로드 중에 연결이
 *   끊긴 경우도 같다. 수동 커밋 넣기는 트랜잭션에 이번 실행의 행만 있을 때만 자동 복구한다(다시 연결하면 앞 실행의 행·비우기를 조용히
 *   잃었다). 다시 시도는 같은 읽기에서 복구가 한 번 실패했어도 다시 연결할 수 있다({@code DBExecUtils.allowRecoveryAgain})
 *   (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-12-07 {@code setInsertSavepoint} 주석: 결과 집합 저장과 원본 읽기도 저장점을 직접 만들어 보므로 {@code supportsSavepoints()}를 켜도
 *   그들의 저장점이 켜지지 않음(앱 변경 291)
 * - 2026-12-07 {@code setInsertSavepoint} 주석: 열 값 목록 읽기도 {@code supportsSavepoints()}를 묻지 않음(앱 변경 294 B). 전에는 그 값을 켜면
 *   열 값 목록의 저장점이 바뀐다고 적었다 (docs/chromite/swing-grid-column-filters.md "같은 실행 문맥인 이유")
 * - 2026-12-07 Chromite: 대상 테이블 DDL이 사용자의 열린 트랜잭션을 묻지 않고 커밋하지 않음(앱 변경 301). DDL은 메타데이터 세션에서 실행되고
 *   커밋되는데({@code DatabaseTransferUtils.executeDDL}, MariaDB·Oracle은 DDL이 스스로 커밋), 단일 연결·내장 드라이버에서는 그 세션이 쿼리 창이
 *   함께 쓰는 주 세션이다. 그 세션에 열린 트랜잭션이 있으면 새 연결로 넣을 때는 DDL도 자기 연결에서 실행하고, 아니면 넣기의 질문을 DDL 전에
 *   묻는다({@link #createTargetDatabaseObjects}). 전에는 넣기의 질문({@link #endOpenTransaction})보다 DDL의 커밋이 먼저라 질문이 나오지 않았다.
 *   DDL 전에는 대상 테이블이 모델에 없으므로 질문에 대상 컨테이너와 새 이름을 보임({@link #getTargetName}) (docs/chromite/swing-data-transfer.md "취소·실패 때 넣기 트랜잭션")
 * - 2026-12-26 {@link #endOpenTransaction}의 답을 자동 커밋에서 BEGIN으로 연 트랜잭션에도 실행. 전에는 물은 뒤 드라이버의 커밋·롤백을 불러 드라이버가
 *   거절했고 넣기가 시작되지 않았다 (작업 751, docs/chromite/transactions.md "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-27 저장점이 없는 서버에는 삽입 저장점을 보내지 않음. 그 실패가 넣기의 트랜잭션을 중단시켰다
 *   (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 새 연결 없는 넣기는 삽입 저장점을 둔 동안 연결을 쥠({@link #holdInsert}). 실패한 삽입을 되돌리면 그 사이 같은 세션에서
 *   실행된 사용자의 문장도 말없이 되돌아갔다 (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 * - 2026-12-27 새 연결 없는 넣기가 연결을 잃으면 다음 세션을 사용자의 커밋 방식으로 엶({@link #closeExporter})
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 {@code stopWhenOutcomeUnknown}: 시간이 다 된 커밋도 답이 오지 않은 커밋으로 보고, 행이 없는 커밋(테이블 비우기만)도 롤백했다고 알리지 않음 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 대상 테이블을 만들다 취소하면 만든 문장과 하지 않은 문장을 알림 (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 취소를 누른 뒤의 삽입 오류도 그 취소가 아니면(끊긴 연결) 오류로 끝남. 질문은 하지 않음 (작업 883,
 *   docs/chromite/swing-data-transfer.md "취소한 전송의 오류")
 * - 2026-12-27 Chromite: 끝난 뒤의 처리기를 성공한 전송에만 부름(processError를 지움) (작업 892)
 * - 2026-12-27 자동 커밋 넣기를 취소했을 때 결과를 모르는 행을 알림({@link #describeInDoubt}). 드라이버가 스스로 만든 취소·시간 초과 오류(SQL Server)는
 *   한 행짜리 문장도 결과를 모름: 전에는 그 행을 쓰이지 않은 것으로 보고 다시 시도를 물었다 (작업 908,
 *   docs/chromite/swing-data-transfer.md "자동 커밋 넣기의 취소")
 * - 2026-12-27 중복이라 건너뛴 행의 수를 실행 로그에 남기고 돌려줌({@link #describeRowsLeftOut}). 전에는 말없이 빠졌다 (작업 915,
 *   docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-27 INSERT 변형(INSERT IGNORE 등)이 넣지 않은 행의 수도 같은 곳에 알림. 마법사와 저장된 작업이 같은 글을 쓰도록
 *   글을 여기서 만듦({@link #describeRowsLeftOut}) (작업 919, docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-27 실패한 실행에서 들어가 남은 행도 수에 더함. 그 실행의 통계가 오류와 함께 사라졌다 (작업 921, docs/chromite/swing-data-transfer.md "넣은 행의 수")
 * - 2026-12-27 비트 열(BIT(n), varbit)의 값을 숫자 열에 그 비트의 수로 넣음({@link #getNumberOfBits}). 전에는 비트 글자를 십진수로 읽어
 *   b'101'이 101이 되었다 (작업 933, docs/chromite/swing-data-transfer.md "비트 열")
 * - 2026-12-27 들어가지 않는 비트를 거절하는 글을 정수와 같은 곳에서 만듦. 큰 수는 값 처리기가 이제 자르지 않으므로 서버가 거절함 (작업 937,
 *   docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 숫자, 참거짓, 날짜 열로 가는 긴 글자(Oracle CLOB, JSON, XML)를 글자로 읽고 이진 값은 거절함({@link #readLongText}). 숫자 열에서
 *   알림 없이 NULL이 되었다 (작업 949, docs/chromite/swing-data-transfer.md "값이 될 수 없는 것")
 * - 2026-12-28 날짜가 필요한 열로 가는 시각만 있는 글을 거절함({@link #checkDateText}). 1970-01-01의 시각으로 저장되었다. 원본의 시각 열은 그대로
 *   그 날짜로 들어감 (작업 941, docs/chromite/date-input.md)
 * - 2026-12-28 대상의 값 처리기가 긴 글을 글로 바꾼 뒤 원본의 값을 놓음: 큰 값의 임시 파일이 남는다 (작업 971,
 *   docs/chromite/sqlite-type-mapping.md)
 * - 2026-12-28 다른 DB의 글을 이진 열에 그 글의 바이트로 넣음({@link #getTextBytes}). SQL Server와 Oracle BLOB에서 '12'가 0x12가 되었다
 *   (작업 1012, docs/chromite/swing-data-transfer.md "이진 열에 넣는 글")
 * - 2026-12-28 원본 열이 선언한 길이보다 긴 글자(SQLite)가 대상 열에도 들어가지 않으면 거절함({@link #refuseTooLongText}). 서버에 따라 말없이
 *   잘렸다 (작업 1060, docs/chromite/sqlite-text-length.md)
 * - 2026-12-28 SQL Server의 {@code geometry} 열로 가는 글자를 바이트로 바꾸지 않음({@link #FORMED_BINARY_TYPES}) (작업 1056,
 *   docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-28 원본 파일을 끝까지 읽지 못하면 남은 행을 넣지 않음({@link #stopLoad}). 읽은 행을 말없이 커밋했다
 *   (작업 1078, docs/chromite/swing-data-transfer.md "가져올 파일의 인코딩")
 * - 2026-12-28 대량 로드는 모든 행을 넣거나 하나도 넣지 않음. 어떤 오류든 그 앞의 행을 커밋했다. 비운 테이블이 그대로면 오류가 말함
 *   (작업 1096, docs/chromite/swing-data-transfer.md "대량 로드의 오류")
 * - 2026-12-28 대량 로드의 롤백 알림은 전에 커밋한 행이 남아 있다고 하지 않음. 그런 행이 없다 (작업 1096, 같은 절)
 * - 2026-12-28 파일의 빈 칸은 비트 열에서 언제나 NULL. 대량 로드는 varbit에 빈 비트열을 넣었다
 *   (작업 1095, docs/chromite/swing-data-transfer.md "varbit의 빈 비트열")
 * - 2026-12-28 파일의 글을 이진 열에 넣을 때 가져오기 설정과 16진수 표시로 바이트를 정함({@link #getFileBytes}). 같은 파일이 DB마다 다른
 *   값이 되었다 (작업 1007, docs/chromite/swing-data-transfer.md "가져온 이진 값")
 * - 2026-12-28 비트 형식이 바탕인 도메인도 비트 열로 봄({@link #isBitString}). '1010'이 '10'이 되었다 (작업 1105,
 *   docs/chromite/swing-data-transfer.md "비트 형식이 바탕인 도메인")
 * - 2026-12-28 파일과 글 열의 시간대 없는 시각을 순간을 담는 열에 넣을 때 앱이 순간을 정함({@link #getInstant}). SQL Server는 +00:00으로
 *   읽었다 (작업 977, docs/chromite/date-input.md "순간을 담는 열")
 * - 2026-12-28 대상 테이블을 만들다 오류가 나면 적용한 문장과 남은 문장을 말함. 빈 테이블이 말없이 남았다 (작업 1128,
 *   docs/chromite/swing-data-transfer.md "대상 테이블을 만들다 취소하면")
 * - 2026-12-28 바이트의 형식을 말하지 않는 글이 이진 열로 가면 거절함({@link #getFileBytes}, {@link #findBinaryColumn}). DB마다 글자나 16진수로
 *   다르게 읽었다 (작업 1007, docs/chromite/swing-data-transfer.md "가져온 이진 값")
 * - 2026-12-28 서버에 아직 트랜잭션이 없는데 끝난 것으로 보지 않음: MySQL과 MariaDB는 첫 문장이 트랜잭션을 연다. 앱이 파일의 처음 두 행을 거절하면
 *   모두 건너뛰기가 넣기를 멈췄다. 스스로 커밋하는 TRUNCATE도 되돌렸다고 하지 않음({@link #hasNoTransaction}) (작업 1123,
 *   docs/chromite/swing-data-transfer.md "오류가 트랜잭션을 끝내는 DB의 건너뛰기")
 * - 2026-12-28 트랜잭션이 없는 테이블(MyISAM)은 트랜잭션 없이 넣음({@link #canRollBackRows}). 묶음의 첫 실행이 실패하면 앞의 행이 두 번 들어갔다 (같은 작업)
 * - 2026-12-29 행의 NULL을 값으로 넣음({@link DBSDataManipulator#OPTION_WRITE_NULLS}). 한 행씩 넣으면 대상 열의 기본값이 저장되었다 (작업 1191,
 *   docs/chromite/swing-data-transfer.md "기본값이 있는 열의 NULL")
 * - 2026-12-29 UTF-8 글이 아닌 이진 값이 글자 열로 가면 거절함({@link #refuseDamagedText}). 알 수 없는 바이트가 말없이 U+FFFD로 저장되었다
 *   (작업 1013, docs/chromite/swing-data-transfer.md "글자 열에 넣는 이진 값")
 * - 2026-12-29 새 열의 형식이 첫 행의 값으로 정해졌고 뒤 행의 값이 그 형식에 맞지 않으면 거절함({@link #refuseInexactValue}). SQLite 쿼리의
 *   글 '007'이 7로 저장되었다 (작업 1004, docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2026-12-29 매핑한 원본 열이 결과에 없으면 쓰기 전에 멈춤({@link #checkMappedColumns}). 그 열의 값이 말없이 빠졌다 (작업 1229,
 *   docs/chromite/swing-data-transfer.md "결과에 없는 원본 열")
 * - 2026-12-29 다시 만들 대상을 지우기 전에 원본 테이블의 열을 확인함({@link #checkSourceColumns}) (작업 1249, 같은 문서)
 * - 2026-12-29 정밀도 없는 수의 새 열에 앱이 고른 형식이 담지 못하는 수를 거절함({@link DBStructUtils#isNumberHeld}). 약 16자리로 줄거나 0이 되었다
 *   (작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2026-12-29 글로 읽은 수(PostgreSQL money)를 수 열에 수로 넣음({@link DBDNumberTextHandler}). 다른 DB는 {@code $12.34}를 거절했다 (작업 909,
 *   docs/chromite/swing-data-transfer.md "PostgreSQL의 money")
 * - 2026-12-29 모든 열을 건너뛰면 대상을 건드리기 전에 거절함({@link #checkMappedColumns}). 원본의 행 수만큼 빈 행을 넣고 성공이라 했다
 *   (작업 1269, docs/chromite/swing-data-transfer.md "모든 열을 건너뛴 테이블")
 * - 2026-12-29 원본의 두 열이 대상의 한 열로 가거나 대상 열의 이름을 SQL이 다른 열로 읽으면 대상을 건드리기 전에 거절함
 *   ({@link #checkTargetColumns}) (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 * - 2026-12-29 정수 열로 가는 소수를 거절함({@link #refuseFraction}). 2.7이 알림 없이 2, Oracle에서는 3이 되었다 (작업 1251,
 *   docs/chromite/swing-data-transfer.md "정수 열로 옮기는 소수")
 * - 2026-12-29 넣은 번호를 대상의 카운터가 따라가지 않았으면 결과와 로그에 고치는 문장을 적음({@link #describeCountersBehind}). 다음에 넣는 행이
 *   키 중복으로 실패했다 (작업 1275, docs/chromite/swing-data-transfer.md "번호를 매기는 카운터")
 * - 2026-12-29 저장한 작업이 모르는 원본 열은 결과에 있어도 건너뛰고 이름을 알림({@link #describeColumnsNotMapped}) (작업 1256,
 *   docs/chromite/swing-data-transfer.md "저장한 작업이 모르는 열")
 * - 2026-12-29 저장한 작업은 첫 테이블을 쓰거나 만들기 전에 모든 원본 테이블의 열을 확인함({@link #checkSourceColumns}) (작업 1302, 같은 문서
 *   "원본에서 사라진 열")
 * - 2026-12-29 대상이 한 이름으로 보는 두 열(a와 A)도 대상을 건드리기 전에 거절함({@link #checkTargetColumns}): "다시 만들기"가 기존 테이블을 지운 뒤
 *   CREATE TABLE이 거절되어 테이블이 없어졌다 (작업 1282, docs/chromite/swing-data-transfer.md "대상이 같은 이름으로 보는 두 열")
 * - 2026-12-30 글을 받는 열에 드라이버의 객체를 넣을 때 원본 처리기의 글을 씀({@link #getDriverObjectText}). H2 기하의 SRID, Z, M이 말없이 빠졌다
 *   (작업 1322, docs/chromite/swing-data-transfer.md "드라이버 객체의 글"). Agent의 {@code copyTable}도 씀 (작업 1329, docs/chromite/ai-agent.md "copyTable의 기하와 객체")
 * - 2026-12-30 읽지 못하거나 대상의 값으로 바꾸지 못한 값, 식의 오류도 넣을 때 거절함({@link #refuseValue}). 행을 읽다가 오류를 내어 건너뛰기를 묻지 않고
 *   옮기기가 끝났다 (작업 1264, docs/chromite/swing-data-transfer.md "행을 읽을 때 거절하는 값")
 * - 2026-12-30 바이트가 글이 아닌 형식(hierarchyid, rowversion, 기하, VECTOR)의 값을 글자 열에 넣지 않음({@link #getBinaryForm}). 바이트가 우연히
 *   UTF-8 글이면 {@code /1/2/}가 {@code [@}로 저장되었다 (작업 1328, docs/chromite/swing-data-transfer.md "글자 열에 넣는 이진 값")
 * - 2026-12-30 PostgreSQL {@code timestamptz}처럼 오프셋 없이 읽은 순간을 글자 열에 오프셋과 함께 넣음({@link #getDriverObjectText}) (작업 1327,
 *   docs/chromite/exact-times.md "글자 열로 복사하는 순간")
 * - 2026-12-30 끝까지 읽은 원본({@link #sourceRead})에 행이 없어도 비우기를 커밋하고, 비운 테이블을 결과에 적음({@link #describeEmptied}). TRUNCATE를
 *   바로 커밋하지 않는 DB에는 옛 행이 남았다 (작업 1311, docs/chromite/swing-data-transfer.md "행이 없는 원본과 비우기")
 * - 2026-12-30 열이 말없이 다른 값으로 저장할 수를 행을 말하며 거절함({@link DBSLimitedDecimal#isStoredAsAnother}). SQLite의 수 열에서 NaN이 NULL이 되었다
 *   (작업 1354, docs/chromite/sqlite-type-mapping.md "NaN과 값이 없는 기하")
 * - 2026-12-30 바이트 배열로 온 이진 값도 글자 열에는 글로 바꾸거나 거절함({@link #getBytesText}). Oracle CLOB에 16진수 글이 저장되었다 (작업 1360,
 *   docs/chromite/swing-data-transfer.md "글자 열에 넣는 이진 값")
 * - 2026-12-30 MySQL·MariaDB {@code TIMESTAMP}에 넣거나 거기서 읽은 순간을 세션의 시간대로 바꿈({@link #getSessionTime},
 *   {@link #getSourceInstant}). 세션의 시간대가 앱과 다르면 그 차이만큼 다른 순간이 되었다 (작업 1359, docs/chromite/swing-data-transfer.md
 *   "MySQL과 MariaDB의 TIMESTAMP")
 * - 2026-12-30 글자 열에 넣는 기하의 글에 SRID를 적음({@link #getDriverObjectText}). 좌표만 남아 어느 좌표계의 값인지 알 수 없었다. 그 글이 열보다
 *   길면 행과 열을 말하며 거절함({@link #refuseTooLongGeometry}) (작업 1355, docs/chromite/swing-data-transfer.md "글자 열에 넣는 기하")
 * - 2027-01-02 원본 열의 형식이 있어야 아는 것(순간, 비트)을 대상의 값 처리기에 물음({@link DBDCopiedValueHandler}) (작업 1356·1380,
 *   docs/chromite/swing-data-transfer.md "원본 열의 형식을 아는 값")
 * - 2027-01-02 앱이 기하 형식으로 만든 새 열이 담지 못하는 기하를 행과 열, 피할 방법을 말하며 거절함({@link #refuseGeometry}). 전에 만들던 글자 열은
 *   모든 기하를 받았다 (작업 1355, docs/chromite/swing-data-transfer.md "다른 DB의 기하를 옮길 새 열")
 * - 2027-01-02 배열의 요소도 정수 열로 가는 소수를 거절함({@link WholeNumberColumns#findFraction}). {@code INT ARRAY}와 {@code numeric(10,0)[]}에서 1.5가 말없이 2가 되었다
 *   (작업 1411, docs/chromite/swing-data-transfer.md "정수 열로 옮기는 소수")
 * - 2027-01-02 값을 옮기지 않는 자동 생성 열이 새 테이블에서 값을 꼭 받아야 하는 열이 되었으면 첫 행에서 열 이름과 피할 방법을 말하며 멈춤
 *   ({@link #findColumnWithoutValues}). 전에는 모든 행이 서버의 오류로 거절되었다. 행이 없는 원본은 전처럼 빈 테이블이 된다 (작업 1395,
 *   docs/chromite/swing-data-transfer.md "번호를 옮기지 않는 새 테이블")
 * - 2027-01-02 그런 열은 INSERT IGNORE 같은 변형을 골라도 거절함({@link #isLeftToServer}). 서버가 모든 행에 같은 키를 넣거나 행을 건너뛰어, 첫 행만
 *   남거나 한 행도 남지 않았다 (작업 1436, 같은 문서의 같은 곳)
 * - 2027-01-02 식과 가상 열은 원본 행을 읽음({@code sourceRow}): 대상의 순서로 놓이고 앞의 변환이 바꾼 값을 원본의 순서로 읽어, 건너뛴 열이 있으면
 *   다른 열의 값이 저장되었다 (작업 1456, docs/chromite/swing-data-transfer.md "식이 읽는 원본 행")
 */
@DBSerializable(DatabaseTransferConsumer.NODE_ID)
public class DatabaseTransferConsumer implements IDataTransferConsumer<DatabaseConsumerSettings, IDataTransferProcessor>,
        IDataTransferNodePrimary, DBPReferentialIntegrityController {
    private static final Log log = Log.getLog(DatabaseTransferConsumer.class);

    public static final String NODE_ID = "databaseTransferConsumer";
    private static final Set<String> BIT_STRING_TYPES = Set.of("bit", "varbit", "bit varying");
    private static final Pattern BIT_STRING = Pattern.compile("[01]+");
    // Also with words between, as CREATE COLUMN TABLE of SAP HANA
    private static final Pattern CREATE_TABLE_PATTERN = Pattern.compile("\\s*CREATE\\s+(\\w+\\s+){0,3}TABLE\\s", Pattern.CASE_INSENSITIVE);
    private static final char REPLACEMENT_CHARACTER = '\uFFFD';
    // Of a double. A FLOAT with more binary digits (Oracle) holds every integer of 64 bits
    private static final int DOUBLE_BINARY_PRECISION = 53;
    private static final int MAX_REFUSED_TEXT_LENGTH = 100;
    // Binary types of SQL Server whose bytes have a form of their own. It stores other bytes in a hierarchyid and can't read them
    private static final Set<String> FORMED_BINARY_TYPES = Set.of("hierarchyid", "geography", "geometry");
    // The counter of SQL Server. Other databases have a time by the name timestamp
    private static final Set<String> ROW_VERSION_TYPES = Set.of("timestamp", "rowversion");
    private static final String VECTOR_TYPE = "vector";
    // Well above the longest number a column can be declared for (PostgreSQL's numeric: 1000 digits). Drivers and servers
    // put the whole text into their error
    private static final int MAX_LONG_TEXT_LENGTH = 2000;

    private final DBCStatistics statistics = new DBCStatistics();
    private DatabaseConsumerSettings settings;
    private DatabaseMappingContainer containerMapping;
    private ColumnMapping[] columnMappings;
    private DBDAttributeBinding[] sourceBindings;
    // For expressions, which read the columns of the source row by name, also those that are not copied. 0 if there are none
    private int sourceRowLength;
    // Large values of the source row whose storage a value for the target uses, which is read when the row is inserted
    private final Set<Object> sharedContents = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean selectedColumnsOnly;
    private DBCExecutionContext targetContext;
    private DBCSession targetSession;
    private DBSDataManipulator.ExecuteBatch executeBatch;
    private boolean useDirectTarget;
    private boolean targetTableCreated;
    // Why no row of the source can be written, told at the first one. Null if they can
    private String rowRefusal;
    private DBSDataBulkLoader.BulkLoadManager bulkLoadManager;
    // Null when no column has a counter that the numbers written don't move
    private TransferredNumbers numbers;
    // By column, read after the last commit
    private Map<String, String> countersBehind = Map.of();
    @Nullable
    private BinaryTextFormat binaryTextFormat;
    private long rowsExported = 0;
    private boolean ignoreErrors = false;

    private List<DBSAttributeBase> targetAttributes;
    private boolean useIsolatedConnection;
    private Boolean oldAutoCommit;
    // What the load transaction holds that is not committed yet (manual commit): told to the user when it is rolled back
    private boolean truncateUncommitted;
    private boolean truncated;
    // The producer read its source to the end: only then is a load without rows a source without rows
    private boolean sourceRead;
    // The table was emptied for good, and the source had no rows for it
    private boolean emptied;
    private long rowsCommitted;
    // Rows inserted in the load transaction by earlier executions (manual commit): lost if the database ends the transaction
    private boolean executedUncommitted;
    // The driver cannot set savepoints (then none is tried again in this load) or cannot release them (SQL Server, Oracle:
    // they stay until the commit)
    private boolean savepointUnsupported;
    private boolean savepointReleaseUnsupported;
    // From the insert savepoint until it is released or rolled back to, in a session that the user works in too
    private DBCTransactionManager.ConnectionHold insertHold;
    // An insert error stopped the load (Stop, or rows lost with the transaction): the end of the fetch inserts nothing more
    private boolean insertStopped;
    // Rows the user skipped after insert errors (not in the table), in all and up to the last commit: left out of the
    // counts told when the outcome of rows is unknown
    private long rowsSkipped;
    private long rowsSkippedCommitted;
    // Rows left out by "Ignore duplicate rows", nobody was asked about them
    private long duplicateRowsSkipped;

    // Used only for non-explicit import
    // In this case consumer will be replaced with explicit consumers during configuration
    private DBSObjectContainer targetObjectContainer;
    // Used in deserialized or directly instantiated consumers
    private DBSDataManipulator localTargetObject;

    private boolean isPreview;
    private List<Object[]> previewRows;
    private DBDAttributeBinding[] rsAttributes;
    private DBSObjectContainer container;

    // Of the databases whose sessions exchange instants as wall times, null for others
    @Nullable
    private DBDSessionZone sourceZone;
    @Nullable
    private DBDSessionZone targetZone;

    public void setContainer(DBSObjectContainer container) {
        this.container = container;
    }

    public static class ColumnMapping {
        public DBDAttributeBinding sourceAttr;
        public DatabaseMappingAttribute targetAttr;
        public DBDValueHandler sourceValueHandler;
        public DBDValueHandler targetValueHandler;
        public int targetIndex = -1;
        public IDataTransferAttributeTransformer valueTransformer;
        public Map<String, Object> valueTransformerProperties;
        // Of a text without an offset, null if the target takes it as it is
        @Nullable
        public ZoneId textZone;
        // Whether the settings of the import name the text zone, not the options
        public boolean fileZone;

        private final boolean sourceBits;
        // The target or the elements of its arrays hold no fraction, and the server, its driver or the value handler would drop one
        private boolean wholeNumbers;
        // Of a source whose numbers are texts, null as long as no value was read
        @Nullable
        private Function<String, BigDecimal> numberReader;
        // The column holds instants as wall times of its session
        private boolean sourceSessionTime;
        private boolean targetSessionTime;
        // The column takes instants, in whatever form
        private boolean targetInstant;
        // Whether the value of the present row is an instant that the session of the target has to get as its wall time
        private boolean instant;

        private ColumnMapping(DBDAttributeBinding sourceAttr) {
            this.sourceAttr = sourceAttr;
            this.sourceBits = isBitString(sourceAttr, sourceAttr.getValueHandler());
        }

        /**
         * Whether the target holds instants that its server takes as wall times of the session.
         */
        public boolean isTargetSessionTime() {
            return targetSessionTime;
        }

        @Override
        public String toString() {
            return sourceAttr + "->" + targetAttr;
        }
    }

    public DatabaseTransferConsumer() {
    }

    public DatabaseTransferConsumer(DBSDataManipulator targetObject) {
        this.localTargetObject = targetObject;
    }

    public DatabaseTransferConsumer(DBSObjectContainer targetObjectContainer) {
        this.targetObjectContainer = targetObjectContainer;
    }

    public DBSObjectContainer getTargetObjectContainer() {
        return targetObjectContainer;
    }

    public ColumnMapping[] getColumnMappings() {
        return columnMappings;
    }

    @Override
    public DBSObject getDatabaseObject() {
        if (targetObjectContainer != null) {
            return targetObjectContainer;
        }
        return containerMapping == null ? localTargetObject : containerMapping.getTarget();
    }

    @Override
    @Nullable
    public DBPProject getProject() {
        return getDataSourceContainer() == null ? null : getDataSourceContainer().getProject();
    }

    protected boolean isPreview() {
        return isPreview;
    }

    protected void setPreview(boolean preview) {
        isPreview = preview;
    }

    protected List<Object[]> getPreviewRows() {
        return previewRows;
    }

    /**
     * @return list of target attributes
     */
    @Nullable
    public List<DBSAttributeBase> getTargetAttributes() {
        return targetAttributes;
    }

    @Override
    public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBException {
        try {
            initExporter(session.getProgressMonitor());
        } catch (DBException e) {
            throw new DBCException("Error initializing exporter", e);
        }
        if (containerMapping == null) {
            throw new DBCException("Internal error: consumer mappings not set");
        }

        sourceRead = false;
        AbstractExecutionSource executionSource = new AbstractExecutionSource(containerMapping.getSource(), targetContext, this);

        boolean dynamicTarget = targetContext.getDataSource().getInfo().isDynamicMetadata();
        DBSDataContainer sourceObject = getSourceObject();
        if (dynamicTarget) {
            // Document-based datasource
            rsAttributes = DBUtils.getAttributeBindings(session, sourceObject, resultSet.getMeta());
        } else {
            rsAttributes = DTUtils.makeLeafAttributeBindings(session, sourceObject, resultSet);
            if (!selectedColumnsOnly && !(sourceObject instanceof DBSDocumentContainer)) {
                checkMappedColumns();
            }
        }

        DBSDataManipulator targetObject = getTargetObject();
        if (targetObject != null && !isPreview && offset <= 0 && settings.isTruncateBeforeLoad() && (containerMapping == null || containerMapping.getMappingType() == DatabaseMappingType.existing)) {
            // Truncate target tables
            // Note: all implementations support truncate in some way (e.g. DELETE FROM)
            // even if DBSDataManipulator.FEATURE_DATA_TRUNCATE is reported to be not supported.
            if (targetObject instanceof DBSEntity targetEntity) {
                // The truncate locks the table until the load transaction ends; metadata is read with another session
                // (the metadata context), so the columns the insert needs must be cached before or that read waits forever
                try {
                    targetEntity.getAttributes(targetSession.getProgressMonitor());
                } catch (DBException e) {
                    throw new DBCException("Can't read the columns of " + targetObject.getName(), e);
                }
            }
            try {
                targetObject.truncateData(targetSession, executionSource);
                truncateUncommitted = !hasNoTransaction();
                truncated = true;
            } catch (DBCFeatureNotSupportedException e) {
                log.warn("Table '" + targetObject.getName() + "' doesn't support truncate operation");
            }
        }

        columnMappings = new ColumnMapping[rsAttributes.length];
        sourceBindings = rsAttributes;
        sourceRowLength = 0;
        targetAttributes = new ArrayList<>(columnMappings.length);
        rowRefusal = null;
        for (int i = 0; i < rsAttributes.length; i++) {
            if (isSkipColumn(rsAttributes[i])) {
                if (rowRefusal == null) {
                    rowRefusal = findColumnWithoutValues(rsAttributes[i]);
                }
                continue;
            }
            ColumnMapping columnMapping = new ColumnMapping(rsAttributes[i]);
            if (containerMapping == null) {
                // No explicit mappings. Mapping must be provided by data producer
                // Map all attributes directly.
                if (targetObject instanceof DBSEntity) {
                    try {
                        DBSEntityAttribute attribute = ((DBSEntity) targetObject).getAttribute(session.getProgressMonitor(), columnMapping.sourceAttr.getName());
                        if (attribute != null) {
                            columnMapping.targetAttr = new DatabaseMappingAttribute(null, columnMapping.sourceAttr);
                            columnMapping.targetAttr.setTarget(attribute);
                            columnMapping.targetAttr.setMappingType(DatabaseMappingType.existing);
                        }
                    } catch (DBException e) {
                        log.error("Error getting target attribute");
                    }
                }
                if (columnMapping.targetAttr == null) {
                    throw new DBCException("Can't resolve target attribute for [" + columnMapping.sourceAttr.getName() + "]");
                }
            } else if (sourceObject instanceof DBSDocumentContainer && dynamicTarget) {
                try {
                    DBSDocumentContainer docContainer = (DBSDocumentContainer) (targetObject instanceof DBSDocumentContainer ? targetObject : sourceObject);
                    DBSEntityAttribute docAttribute = docContainer.getDocumentAttribute(session.getProgressMonitor());
                    if (docAttribute != null) {
                        columnMapping.targetAttr = new DatabaseMappingAttribute(containerMapping, columnMapping.sourceAttr);
                        columnMapping.targetAttr.setTarget(docAttribute);
                        columnMapping.targetAttr.setMappingType(DatabaseMappingType.existing);
                    }
                } catch (DBException e) {
                    throw new DBCException("Error getting document attribute", e);
                }
            } else {
                columnMapping.targetAttr = containerMapping.getAttributeMapping(columnMapping.sourceAttr);
                if (columnMapping.targetAttr == null) {
                    String name = CommonUtils.notNull(rsAttributes[i].getLabel(), rsAttributes[i].getName());
                    if (containerMapping.skipUnknownColumn(name)) {
                        log.warn(NLS.bind(DTMessages.database_transfer_consumer_columns_not_mapped,
                            containerMapping.describeSourceColumn(name)));
                        continue;
                    }
                    throw new DBCException("Can't find target attribute [" + columnMapping.sourceAttr.getName() + "]");
                }
            }
            if (columnMapping.targetAttr.getMappingType() == DatabaseMappingType.skip) {
                continue;
            }
            if (columnMapping.targetAttr.getTransformer() != null) {
                try {
                    columnMapping.valueTransformer = columnMapping.targetAttr.getTransformer().createTransformer();
                    columnMapping.valueTransformerProperties = columnMapping.targetAttr.getTransformerProperties();
                } catch (DBException e) {
                    throw new DBCException("Can't create attribute transformer", e);
                }
            }
            if (columnMapping.sourceAttr instanceof DBDAttributeBindingCustom
                || columnMapping.valueTransformer != null && columnMapping.valueTransformer.isRowRead()
            ) {
                sourceRowLength = Arrays.stream(rsAttributes).mapToInt(DBDAttributeBinding::getOrdinalPosition).max().orElse(-1) + 1;
            }
            DBSAttributeBase targetAttr = columnMapping.targetAttr.getTarget();
            if (targetAttr == null) {
                if (isPreview) {
                    targetAttr = new PreviewColumnInfo(null, columnMapping.sourceAttr, columnMapping.targetIndex);
                } else if (columnMapping.targetAttr.getSource() instanceof DBSEntityAttribute || targetObject instanceof DBSDocumentContainer) {
                    // Use source attr. Some datasource (e.g. document oriented do not have strict set of attributes)
                    targetAttr = columnMapping.targetAttr.getSource();
                } else {
                    throw new DBCException("Target attribute for [" + columnMapping.sourceAttr.getName() + "] wasn't resolved");
                }
            }
            columnMapping.sourceValueHandler = columnMapping.sourceAttr.getValueHandler();
            columnMapping.targetValueHandler = DBUtils.findValueHandler(targetContext.getDataSource(), targetAttr);
            if (columnMapping.targetValueHandler instanceof DBDInstantValueHandler handler) {
                columnMapping.textZone = handler.getTextZone(targetAttr, null);
            }
            columnMapping.sourceSessionTime = sourceZone != null && !(columnMapping.sourceAttr instanceof DBDAttributeBindingCustom)
                && isSessionTime(session.getDataSource(), columnMapping.sourceAttr);
            columnMapping.targetSessionTime = isSessionTime(targetContext.getDataSource(), targetAttr);
            columnMapping.targetInstant = isInstantColumn(targetContext.getDataSource(), targetAttr);
            // SQLite keeps a fraction in any column, its handler sends every object
            columnMapping.wholeNumbers = columnMapping.targetAttr.getTarget() != null && (DBStructUtils.isWholeNumberType(targetAttr)
                && Number.class.isAssignableFrom(columnMapping.targetValueHandler.getValueObjectType(targetAttr))
                || targetAttr.getDataKind() == DBPDataKind.ARRAY && WholeNumberColumns.isWholeNumberArray(targetAttr.getFullTypeName()));
            columnMapping.targetIndex = targetAttributes.size();

            columnMappings[i] = columnMapping;

            targetAttributes.add(targetAttr);
        }
        DBSAttributeBase[] attributes = targetAttributes.toArray(new DBSAttributeBase[0]);
        if (!isPreview && numbers == null) {
            numbers = TransferredNumbers.of(targetAttributes);
        }

        Map<String, Object> options = new HashMap<>();
        options.put(DBSDataManipulator.OPTION_USE_MULTI_INSERT, settings.isUseMultiRowInsert());
        options.put(DBSDataManipulator.OPTION_SKIP_BIND_VALUES, settings.isSkipBindValues());

        if (!isPreview && targetObject != null) {
            if (settings.isUseBulkLoad()) {
                DBSDataBulkLoader bulkLoader = DBUtils.getAdapter(DBSDataBulkLoader.class, targetContext.getDataSource());
                if (bulkLoader != null) {
                    try {
                        bulkLoadManager = bulkLoader.createBulkLoad(
                            targetSession, targetObject, attributes, executionSource, settings.getCommitAfterRows(), options);
                    } catch (Exception e) {
                        throw new DBCException("Error creating bulk loader", e);
                    }
                }
            }
            if (bulkLoadManager == null) {
                if (targetObject instanceof DBSDataManipulatorExt) {
                    ((DBSDataManipulatorExt) targetObject).beforeDataChange(targetSession, DBSManipulationType.INSERT, attributes, executionSource);
                }
                executeBatch = targetObject.insertData(
                    targetSession,
                    attributes,
                    null,
                    executionSource,
                    options);
            }
        } else {
            previewRows = new ArrayList<>();
            executeBatch = new PreviewBatch();
        }
    }

    /**
     * Whether the user sends the selected columns of a result only: the mapping has the others too.
     */
    void setSelectedColumnsOnly(boolean selectedColumnsOnly) {
        this.selectedColumnsOnly = selectedColumnsOnly;
    }

    /**
     * Reads one row of a source table whose target will be dropped and made again, to stop before that when a mapped column is
     * missing. A saved task also stops before it makes a table, or writes the first of several. Not a query: it would run twice.
     */
    public void checkSourceColumns(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DatabaseProducerSettings producerSettings,
        boolean severalTables
    ) throws DBException {
        if (containerMapping == null || !(containerMapping.getSource() instanceof DBSEntity)
            || containerMapping.getSource() instanceof DBSDocumentContainer || containerMapping.getMappingType() == DatabaseMappingType.skip
        ) {
            return;
        }
        boolean isDropped = containerMapping.getMappingType() == DatabaseMappingType.recreate && containerMapping.getTarget() != null;
        boolean isEarlier = containerMapping.isSavedTask()
            && (severalTables || containerMapping.getMappingType() != DatabaseMappingType.existing);
        if (!isDropped && !isEarlier) {
            return;
        }
        // Read as the transfer reads: in the same kind of session, whose transaction the producer ends
        DatabaseProducerSettings checkSettings = new DatabaseProducerSettings();
        checkSettings.setOpenNewConnections(producerSettings.isOpenNewConnections());
        checkSettings.setQueryRowCount(false);
        new DatabaseTransferProducer(containerMapping.getSource())
            .transferData(monitor, new SourceColumnCheck(this), null, checkSettings, null, 1);
    }

    /**
     * Stops when a mapped column of the source isn't in what was read, before a row is written or the target is truncated: the
     * rows would have the target's default there. By name, as two columns of one name share the first one's mapping.
     */
    private void checkMappedColumns() throws DBCException {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<DatabaseMappingAttribute> found = Collections.newSetFromMap(new IdentityHashMap<>());
        for (DBDAttributeBinding attribute : rsAttributes) {
            names.add(CommonUtils.notNull(attribute.getLabel(), attribute.getName()));
            found.add(containerMapping.getAttributeMapping(attribute));
        }
        List<String> missing = new ArrayList<>();
        for (DatabaseMappingAttribute mapping : containerMapping.getAttributeMappings()) {
            String name = mapping.getSourceLabelOrName(mapping.getSource(), false, false);
            if (mapping.getMappingType() != DatabaseMappingType.skip && mapping.getMappingType() != DatabaseMappingType.unspecified
                && !found.contains(mapping) && !names.contains(name)) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            throw new DBCException(NLS.bind(DTMessages.database_transfer_consumer_columns_missing,
                containerMapping.getSource().getName(), String.join(", ", missing))); //$NON-NLS-1$
        }
    }

    /**
     * The refusal of the rows when a column that this transfer created gets no values, by the option for generated columns, and
     * its server wants one in every row. An existing table can have a trigger that makes them.
     */
    @Nullable
    private String findColumnWithoutValues(@NotNull DBDAttributeBinding attribute) throws DBCException {
        if (isPreview || !targetTableCreated || containerMapping == null || attribute.isPseudoAttribute()
            || attribute instanceof DBDAttributeBindingCustom
        ) {
            return null;
        }
        DatabaseMappingAttribute mapping = containerMapping.getAttributeMapping(attribute);
        if (mapping == null || mapping.getMappingType() == DatabaseMappingType.skip
            || !(mapping.getTarget() instanceof DBSAttributeNumbering column) || !column.isValueNeeded(targetSession)
            || isLeftToServer(mapping.getTarget())
        ) {
            return null;
        }
        return NLS.bind(DTMessages.database_transfer_consumer_column_without_values,
            containerMapping.getTargetFullName(), mapping.getTarget().getName());
    }

    /**
     * Whether the chosen INSERT variant may fill a column that gets no values. INSERT IGNORE of MySQL and MariaDB stores 0 in every
     * row, which no primary key takes twice. INSERT OR IGNORE of SQLite leaves out all rows, and the other variants are refused.
     */
    private boolean isLeftToServer(@NotNull DBSEntityAttribute column) throws DBCException {
        String insertMethod = settings.getOnDuplicateKeyInsertMethodId();
        if (insertMethod == null || insertMethod.equals(DBSDataManipulator.INSERT_NONE_METHOD)
            || !MappedSourceColumn.MYSQL_DIALECT_ID.equals(column.getDataSource().getSQLDialect().getDialectId())
        ) {
            return false;
        }
        try {
            return !DatabaseTransferUtils.getPrimaryKeyNames(targetSession.getProgressMonitor(), column.getParentObject()).contains(column.getName());
        } catch (DBException e) {
            throw new DBCException("Can't read the primary key of " + column.getParentObject().getName(), e);
        }
    }

    private boolean isSkipColumn(DBDAttributeBinding attr) {
        return attr.isPseudoAttribute() ||
            (!settings.isTransferAutoGeneratedColumns() && attr.isAutoGenerated()) ||
            attr instanceof DBDAttributeBindingCustom;
    }

    @Override
    public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
        if (isTransferCanceled(session)) {
            return;
        }
        if (bulkLoadManager == null) {
            writeRow(session, resultSet);
            return;
        }
        try {
            writeRow(session, resultSet);
        } catch (DBCException | RuntimeException e) {
            // A bulk load sends all rows at the end or none
            throw stopLoad(e.getMessage() == null ? e.toString() : e.getMessage(), e);
        }
    }

    private void writeRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
        if (rowRefusal != null) {
            throw new DBCException(rowRefusal);
        }
        final Object document;

        if (session.getDataSource().getInfo().isDynamicMetadata()) {
            final DBDAttributeBinding attr = DBUtils.getAttributeBindings(session, getSourceObject(), resultSet.getMeta())[0];
            document = attr.getValueHandler().fetchValueObject(session, resultSet, attr, attr.getOrdinalPosition());
        } else {
            document = null;
        }

        Object[] rowValues = new Object[targetAttributes.size()];
        // By the position in the source. The values for the target are in the order of its columns, and transformers replace them
        Object[] sourceRow = sourceRowLength > 0 && document == null ? new Object[sourceRowLength] : null;
        for (int i = 0; i < columnMappings.length; i++) {
            ColumnMapping column = columnMappings[i];
            if (column == null || column.targetIndex < 0) {
                if (sourceRow != null && !(rsAttributes[i] instanceof DBDAttributeBindingCustom)) {
                    sourceRow[rsAttributes[i].getOrdinalPosition()] = readValueNotCopied(session, resultSet, i);
                }
                continue;
            }
            column.instant = false;
            Object attrValue;
            if (column.sourceValueHandler != null) {
                if (column.sourceAttr instanceof DBDAttributeBindingCustom) {
                    attrValue = DBUtils.getAttributeValue(
                        column.sourceAttr, sourceBindings, sourceRow == null ? rowValues : sourceRow);
                } else {
                    try {
                        attrValue = column.sourceValueHandler.fetchValueObject(
                            session,
                            resultSet,
                            column.sourceAttr,
                            column.sourceAttr.getOrdinalPosition());
                    } catch (DBCException | RuntimeException e) {
                        rowValues[column.targetIndex] = refuseValue(column, null, e);
                        setSourceValue(sourceRow, column, rowValues[column.targetIndex]);
                        continue;
                    }
                }
            } else {
                // No value handler - get raw value
                attrValue = resultSet.getAttributeValue(i);
            }
            setSourceValue(sourceRow, column, attrValue);

            if (containerMapping != null && containerMapping.getTarget() instanceof DBSDocumentContainer) {
                rowValues[column.targetIndex] = attrValue;
            } else {
                DatabaseMappingAttribute targetAttr = column.targetAttr;
                DBSTypedObject targetType = targetAttr.getTarget() == null ? targetAttr.getSource() : targetAttr.getTarget();
                if (column.sourceBits && attrValue instanceof String bits && !isBitString(targetType, column.targetValueHandler)) {
                    attrValue = getNumberOfBits(column, bits, targetType);
                } else if (attrValue instanceof DBDContent content && isPlainValue(targetType)) {
                    try {
                        attrValue = readLongText(session, content, targetType);
                    } catch (DBCException | RuntimeException e) {
                        attrValue = refuseValue(column, content, e);
                    } finally {
                        if (sourceRow == null) {
                            content.release();
                        }
                    }
                }
                if (column.sourceValueHandler instanceof DBDNumberTextHandler handler && attrValue instanceof String text
                    && targetType.getDataKind() == DBPDataKind.NUMERIC && !(column.targetValueHandler instanceof DBDNumberTextHandler)
                ) {
                    if (column.numberReader == null) {
                        Function<String, BigDecimal> reader = handler.getNumberReader(session);
                        column.numberReader = reader == null ? unread -> null : reader;
                    }
                    BigDecimal number = column.numberReader.apply(text);
                    // Else the column refuses the text
                    attrValue = number == null ? text : number;
                }
                if (targetAttr.isChosenGeometryType()) {
                    attrValue = refuseGeometry(column, targetType, attrValue);
                }
                Object objectText = getDriverObjectText(
                    column.sourceAttr, column.sourceValueHandler, targetType, column.targetValueHandler, attrValue);
                attrValue = attrValue instanceof DBGeometry && objectText instanceof String text
                    ? refuseTooLongGeometry(column, targetType, text) : objectText;
                attrValue = checkDateText(column, targetType, attrValue);
                if (!(attrValue instanceof RefusedValue)) {
                    // As text or a number what only the driver or the server of the source reads
                    setSourceValue(sourceRow, column, attrValue);
                }
                if (column.sourceSessionTime && column.targetInstant && attrValue != null) {
                    attrValue = getSourceInstant(column.sourceAttr, column.targetSessionTime, resultSet, attrValue);
                }
                // A text without a zone, which the options show and read as if the session had the app's zone
                boolean shownTime = false;
                if (column.textZone != null) {
                    Object instant = getInstant(column, targetType, attrValue, session.getDataSource() instanceof StreamDataSource);
                    shownTime = instant != attrValue && !column.fileZone;
                    attrValue = instant;
                }
                column.instant = column.targetSessionTime && !shownTime && isInstant(column.sourceAttr, attrValue);
                if (!(session.getDataSource() instanceof StreamDataSource)) {
                    attrValue = getTextBytes(column, targetType, attrValue);
                } else if (targetType.getDataKind() == DBPDataKind.NUMERIC && "".equals(attrValue)) { //$NON-NLS-1$
                    // An empty cell of a file has no value. Bit strings are numeric to the model, and one of no bits is a value
                    attrValue = null;
                } else if (attrValue instanceof String text && takesTextBytes(column, targetType)) {
                    attrValue = getFileBytes(column, targetType, text);
                }
                if (targetAttr.isFirstRowType()) {
                    attrValue = refuseInexactValue(column, targetType, attrValue);
                }
                if (column.valueTransformer == null) {
                    attrValue = refuseFraction(column, targetType, attrValue);
                }
                if (targetAttr.isChosenDecimalType()) {
                    if (!DBStructUtils.isNumberHeld(targetType, attrValue)) {
                        attrValue = refuseNumber(
                            column,
                            targetType,
                            CommonUtils.truncateString(String.valueOf(attrValue), MAX_REFUSED_TEXT_LENGTH),
                            DTMessages.database_transfer_consumer_number_not_held);
                    } else if (DBStructUtils.isDecimalWithPrecision(targetType)) {
                        attrValue = roundNumber(targetType, attrValue);
                    }
                }
                if (attrValue instanceof RefusedValue) {
                    // For the batch, which can skip the row
                    rowValues[column.targetIndex] = attrValue;
                    continue;
                }
                Object targetValue;
                try {
                    targetValue = column.targetValueHandler.getValueFromObject(
                        targetSession,
                        targetType,
                        attrValue,
                        false, false);
                    if (targetValue instanceof DBDContent content && (targetValue == attrValue || attrValue instanceof byte[])) {
                        targetValue = getBytesText(column, targetType, content);
                    }
                    if (isDamagedText(column, targetType, attrValue, targetValue)) {
                        targetValue = refuseDamagedText(column, targetType);
                    }
                    if (targetValue != null && targetType instanceof DBSLimitedDecimal decimal && decimal.isStoredAsAnother(targetValue)) {
                        targetValue = refuseNumber(
                            column,
                            targetType,
                            CommonUtils.truncateString(targetValue.toString(), MAX_REFUSED_TEXT_LENGTH),
                            DTMessages.database_transfer_consumer_number_changed);
                    }
                } catch (DBCException | RuntimeException e) {
                    // A large value is read from a file, which reports bytes that are no text
                    targetValue = isBinaryValue(attrValue) && CommonUtils.hasCause(e, CharacterCodingException.class)
                        ? refuseDamagedText(column, targetType)
                        : refuseValue(column, attrValue, e);
                }
                rowValues[column.targetIndex] = targetValue;
                if (attrValue instanceof DBDContent content) {
                    if (targetValue instanceof DBDContent) {
                        sharedContents.add(content);
                    } else if (sourceRow == null) {
                        // The target took the text itself. A long one is in a temporary file
                        content.release();
                    }
                }
            }
        }

        if (session.getDataSource() instanceof StreamDataSource && sourceRow != null) {
            // A file has only texts, and JEXL puts the texts 1 and 2 together to 12. So each is what its column takes it for
            for (ColumnMapping column : columnMappings) {
                if (column != null && column.targetIndex >= 0) {
                    setSourceValue(sourceRow, column, rowValues[column.targetIndex]);
                }
            }
        }

        // Transform value
        for (ColumnMapping column : columnMappings) {
            if (column == null || column.targetIndex < 0) {
                continue;
            }
            if (column.valueTransformer != null) {
                Object attrValue = rowValues[column.targetIndex];
                try {
                    Object newValue = column.valueTransformer.transformAttribute(
                        session,
                        rsAttributes,
                        document != null ? new Object[]{document} : sourceRow != null ? sourceRow : rowValues,
                        column.sourceAttr,
                        document != null ? document : attrValue,
                        column.valueTransformerProperties);
                    rowValues[column.targetIndex] = sourceRow == null
                        ? newValue : getCopiedValue(column, resultSet, sourceRow, newValue, attrValue);
                    if (rowValues[column.targetIndex] instanceof DBDContent) {
                        sharedContents.add(newValue);
                    }
                } catch (DBException e) {
                    // The settings of the transformer: no row can be written
                    throw getTransformError(column, e);
                } catch (RuntimeException e) {
                    rowValues[column.targetIndex] = refuseValue(column, attrValue, getTransformError(column, e));
                }
                if (column.wholeNumbers) {
                    rowValues[column.targetIndex] = refuseFraction(column, column.targetAttr.getTarget(), rowValues[column.targetIndex]);
                }
            }
        }

        for (ColumnMapping column : columnMappings) {
            if (column != null && column.targetIndex >= 0) {
                if (column.instant) {
                    rowValues[column.targetIndex] = getSessionTime(column, rowValues[column.targetIndex]);
                }
                Object value = rowValues[column.targetIndex];
                if (value != null && !(value instanceof RefusedValue) && column.targetValueHandler instanceof DBDCopiedValueHandler handler) {
                    rowValues[column.targetIndex] = handler.getCopiedValue(
                        targetAttributes.get(column.targetIndex), column.sourceAttr, column.sourceValueHandler, value);
                }
                rowValues[column.targetIndex] = refuseTooLongText(column, rowValues[column.targetIndex]);
            }
        }
        if (sourceRow != null) {
            for (Object value : sourceRow) {
                if (value instanceof DBDContent content && !sharedContents.contains(content)) {
                    content.release();
                }
            }
        }
        sharedContents.clear();

        if (bulkLoadManager != null) {
            bulkLoadManager.addRow(targetSession, rowValues);
        } else {
            executeBatch.add(rowValues);
        }
        if (numbers != null) {
            numbers.hold(rowValues);
            if (bulkLoadManager != null) {
                // It writes all rows or none
                numbers.executed(true);
            }
        }

        rowsExported++;
        // No need. monitor is incremented in data reader
        //session.getProgressMonitor().worked(1);

        insertBatch(false);
    }

    private void setSourceValue(@Nullable Object[] sourceRow, @NotNull ColumnMapping column, @Nullable Object value) {
        // The position of a virtual column is behind those of the source, its value is calculated wherever it is read
        if (sourceRow != null && !(column.sourceAttr instanceof DBDAttributeBindingCustom)) {
            int position = column.sourceAttr.getOrdinalPosition();
            if (sourceRow[position] instanceof DBDContent content && content != value && !sharedContents.contains(content)) {
                // Replaced by its text
                content.release();
            }
            sourceRow[position] = value;
        }
    }

    /**
     * A source value that only expressions can read. One that can't be read stops no row but those whose expression names it.
     * A number of a file is its text, and the import has found out which columns have numbers.
     */
    @Nullable
    private Object readValueNotCopied(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, int index) {
        DBDAttributeBinding attribute = rsAttributes[index];
        try {
            Object value = attribute.getValueHandler().fetchValueObject(
                session, resultSet, attribute, attribute.getOrdinalPosition());
            return session.getDataSource() instanceof StreamDataSource && attribute.getDataKind() == DBPDataKind.NUMERIC
                && value instanceof String text ? CommonUtils.isEmptyTrimmed(text) ? null : new BigDecimal(text.trim()) : value;
        } catch (DBCException | RuntimeException e) {
            return new DBDValueError(e);
        }
    }

    /**
     * An expression can give a value of the source row as it is. An object of the source, such as a large value, an array or a
     * time of its session, has to be made one of the target. So has a text that goes into a column of large values.
     *
     * @param ownValue the value of the column itself, made ready for the target
     */
    @Nullable
    private Object getCopiedValue(
        @NotNull ColumnMapping column,
        @NotNull DBCResultSet resultSet,
        @NotNull Object[] sourceRow,
        @Nullable Object value,
        @Nullable Object ownValue
    ) throws DBCException {
        if (value == null) {
            return null;
        }
        if (!(column.sourceAttr instanceof DBDAttributeBindingCustom) && sourceRow[column.sourceAttr.getOrdinalPosition()] == value) {
            return ownValue;
        }
        DBSAttributeBase target = targetAttributes.get(column.targetIndex);
        Object given = value;
        if (value instanceof String text) {
            if (!DBDContent.class.isAssignableFrom(column.targetValueHandler.getValueObjectType(target))) {
                return value;
            }
            if (takesBytes(target, column.targetValueHandler)) {
                given = text.getBytes(StandardCharsets.UTF_8);
            }
        } else {
            DBDAttributeBinding giver = value instanceof Number || value instanceof Boolean ? null : Arrays.stream(rsAttributes)
                .filter(attribute -> !(attribute instanceof DBDAttributeBindingCustom) && sourceRow[attribute.getOrdinalPosition()] == value)
                .findFirst()
                .orElse(null);
            if (giver == null) {
                return value;
            }
            if (sourceZone != null && column.targetInstant && isSessionTime(giver.getDataSource(), giver)) {
                given = getSourceInstant(giver, column.targetSessionTime, resultSet, value);
            }
            column.instant = column.targetSessionTime && isInstant(giver, given);
        }
        try {
            return column.targetValueHandler.getValueFromObject(targetSession, target, given, false, false);
        } catch (DBCException | RuntimeException e) {
            return refuseValue(column, value, e);
        }
    }

    @NotNull
    private static DBCException getTransformError(@NotNull ColumnMapping column, @NotNull Exception error) {
        // A task keeps only this message. Wrong settings end it, and the user has to see what is wrong
        return new DBCException(
            "Error transforming attribute '" + column.sourceAttr.getName() +
                "' value with transformer '" + column.targetAttr.getTransformer().getName() + "'" +
                (error instanceof DBException ? ": " + error.getMessage() : ""), error);
    }

    /**
     * A value that can't be read or made ready for its column, for the batch: it asks whether to skip the row, as it does for a
     * value that fails when it is bound. An error thrown here would end the transfer without that question.
     *
     * @throws DBCException if the error is not one of this row only, or if there is nobody to ask: the preview and a bulk load
     */
    @NotNull
    private RefusedValue refuseValue(
        @NotNull ColumnMapping column,
        @Nullable Object value,
        @NotNull Exception error
    ) throws DBCException {
        DBCException refusal = error instanceof DBCException dbe
            ? dbe
            : new DBCException(CommonUtils.toString(error.getMessage(), error.toString()), error);
        if (isPreview || bulkLoadManager != null || targetSession.getProgressMonitor().isCanceled()
            || DBExecUtils.discoverErrorType(targetSession.getDataSource(), error) == DBPErrorAssistant.ErrorType.CONNECTION_LOST
            || DBExecUtils.discoverErrorType(column.sourceAttr.getDataSource(), error) == DBPErrorAssistant.ErrorType.CONNECTION_LOST
        ) {
            throw refusal;
        }
        String text = value == null || value instanceof DBDValue || value instanceof byte[]
            ? "[" + column.sourceAttr.getTypeName() + "]"
            : CommonUtils.truncateString(value.toString(), MAX_REFUSED_TEXT_LENGTH);
        return new RefusedValue(text, refusal);
    }

    /**
     * Only for a text longer than its own column declares, which no other database than SQLite has. What fits its column but not
     * the target's is left to the server, which takes the padding of a CHAR(10) into a VARCHAR(5) by the SQL standard. So is
     * every target without a length of texts: the model tells 16 for a uniqueidentifier. Between two databases of one dialect
     * the target keeps such a text as the source does.
     */
    @Nullable
    private Object refuseTooLongText(@NotNull ColumnMapping column, @Nullable Object value) throws DBCException {
        DBSAttributeBase target = column.targetAttr.getTarget();
        DBSEntityAttribute source = column.sourceAttr.getEntityAttribute();
        if (!(value instanceof String text) || target == null || source == null ||
            !DBStructUtils.isTextWithLength(target) || source.getMaxLength() <= 0 ||
            source.getDataSource().getSQLDialect().getClass() == targetContext.getDataSource().getSQLDialect().getClass()
        ) {
            return value;
        }
        long maxLength = Math.max(source.getMaxLength(), target.getMaxLength());
        if (text.length() <= maxLength || text.codePointCount(0, text.length()) <= maxLength) {
            return value;
        }
        if (bulkLoadManager != null) {
            throw DBValueFormatting.getTooLongError(text, target);
        }
        return new RefusedValue(text, DBValueFormatting.getTooLongError(text, target));
    }

    /**
     * A text that was just short enough without the SRID. The servers refuse it too, but not all of them name the row and the
     * column, and none tells where the longer text comes from.
     */
    @NotNull
    private Object refuseTooLongGeometry(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType,
        @NotNull String text
    ) throws DBCException {
        if (column.valueTransformer != null || !DBStructUtils.isTextWithLength(targetType)
            || text.codePointCount(0, text.length()) <= targetType.getMaxLength()
            || DatabaseMappingContainer.SQLITE_DIALECT_ID.equals(targetContext.getDataSource().getSQLDialect().getDialectId())
        ) {
            return text;
        }
        DBCException error = new DBCException(NLS.bind(DTMessages.database_transfer_consumer_geometry_too_long, new Object[]{
            String.valueOf(rowsExported + 1), column.targetAttr.getTargetName(), targetType.getFullTypeName(),
            CommonUtils.truncateString(text, MAX_REFUSED_TEXT_LENGTH)}));
        if (bulkLoadManager != null) {
            // A bulk load binds nothing
            throw error;
        }
        return new RefusedValue(text, error);
    }

    /**
     * A geometry that the column doesn't store. The user didn't choose its type, so the message tells the one that stores it.
     */
    @Nullable
    private Object refuseGeometry(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType,
        @Nullable Object value
    ) throws DBCException {
        String refusedPart = value == null || value instanceof RefusedValue
            ? null : GISGeometryLimits.findRefusedPart(
                column.targetValueHandler, value, bulkLoadManager == null && settings.isSkipBindValues());
        if (refusedPart == null) {
            return value;
        }
        if (!(value instanceof DBGeometry) && !(value instanceof Geometry)) {
            // Bytes that are no geometry, which SQLite can have: a text column would not hold them
            return refuseDamagedText(column, targetType);
        }
        String text = CommonUtils.truncateString(value.toString(), MAX_REFUSED_TEXT_LENGTH);
        DBCException error = new DBCException(NLS.bind(DTMessages.database_transfer_consumer_geometry_not_held, new Object[]{
            String.valueOf(rowsExported + 1), column.targetAttr.getTargetName(), targetType.getFullTypeName(), text, refusedPart}));
        if (bulkLoadManager != null) {
            // A bulk load binds nothing
            throw error;
        }
        return new RefusedValue(text, error);
    }

    /**
     * The source handler's text of an object of the driver, for a column that takes texts. The text of the object itself may
     * leave a part of the value out: that of an H2 geometry has no SRID, Z and M, and that of an instant no offset. The geometries
     * that the model wraps keep their SRID beside the text, which gets it here in the form that every geometry handler reads.
     * Numbers, truth values and other times, standard Java values, arrays and other wrapped values have rules of their own.
     *
     * @return the value itself if the handler has no text of its own for it
     */
    @Nullable
    public static Object getDriverObjectText(
        @NotNull DBSTypedObject sourceType,
        @Nullable DBDValueHandler sourceValueHandler,
        @NotNull DBSTypedObject targetType,
        @NotNull DBDValueHandler targetValueHandler,
        @Nullable Object value
    ) {
        if (value != null && sourceValueHandler instanceof DBDInstantValueHandler instantHandler
            && !isPlainValue(targetType) && !isBinary(targetType) && takesTexts(targetType, targetValueHandler)
        ) {
            String text = instantHandler.getInstantText(sourceType, value);
            if (text != null) {
                return text;
            }
        }
        if (value instanceof DBGeometry geometry && !geometry.isNull() && geometry.getSRID() != 0
            && !isPlainValue(targetType) && !isBinary(targetType) && takesTexts(targetType, targetValueHandler)
        ) {
            String text = geometry.toString();
            return text.startsWith("SRID=") ? text : "SRID=" + geometry.getSRID() + ";" + text; //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (value == null || value instanceof RefusedValue || value instanceof DBDValue || value.getClass().isArray()
            || value.getClass().getName().startsWith("java.")
            || sourceValueHandler == null || isPlainValue(sourceType) || !takesTexts(targetType, targetValueHandler)
        ) {
            return value;
        }
        // The text that is typed into a cell: NATIVE may have quotes, and UI follows the formats of the grid
        String text = sourceValueHandler.getValueDisplayString(sourceType, value, DBDDisplayFormat.EDIT);
        return text.equals(DBValueFormatting.getDefaultValueDisplayString(value, DBDDisplayFormat.EDIT)) ? value : text;
    }

    /**
     * Whether the column takes the text of an object. An object column takes the object itself. The geometry columns of SQL
     * Server have long values and read a text.
     */
    private static boolean takesTexts(@NotNull DBSTypedObject type, @NotNull DBDValueHandler valueHandler) {
        Class<?> valueType = valueHandler.getValueObjectType(type);
        return DBDContent.class.isAssignableFrom(valueType)
            || type.getDataKind() != DBPDataKind.OBJECT && valueType.isAssignableFrom(String.class);
    }

    /**
     * A text that a date column must refuse stays a {@link DateTimeCustomValueHandler.RefusedText}, other columns take it as text.
     * Of a time of day, only a time column of the source goes into a date column (on 1970-01-01, as its other values do).
     */
    @Nullable
    private Object checkDateText(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType, @Nullable Object value) throws DBCException {
        Object result = value;
        if (value instanceof DateTimeCustomValueHandler.RefusedText refused && targetType.getDataKind() != DBPDataKind.DATETIME) {
            result = refused.text();
        } else if (value instanceof String text
            && column.sourceAttr.getTypeID() != Types.TIME
            && column.targetValueHandler instanceof DateTimeCustomValueHandler handler
            && handler.isDateMissing(targetType, text)
        ) {
            result = new DateTimeCustomValueHandler.RefusedText(text);
        }
        if (result instanceof DateTimeCustomValueHandler.RefusedText && bulkLoadManager != null) {
            // A bulk load binds nothing
            throw DBValueFormatting.getNotBoundError(result, targetType);
        }
        return result;
    }

    /**
     * Reads the zone of the session whose rows come next, if the mapping has a column that needs it.
     */
    void readSourceZone(@NotNull DBCSession session) throws DBCException {
        sourceZone = null;
        DBPDataSource source = session.getDataSource();
        DBDSessionZone.Reader reader = DBUtils.getAdapter(DBDSessionZone.Reader.class, source);
        DBSObjectContainer targetContainer = settings == null ? null : settings.getContainer();
        if (reader == null || containerMapping == null || targetContainer == null) {
            return;
        }
        Collection<DatabaseMappingAttribute> instants = containerMapping.getAttributeMappings(session.getProgressMonitor()).stream()
            .filter(attribute -> attribute.getMappingType() != DatabaseMappingType.skip
                && (attribute.getTarget() == null || isInstantColumn(targetContainer.getDataSource(), attribute.getTarget())))
            .toList();
        // An expression can give the time of any column
        boolean expression = instants.stream().anyMatch(attribute -> attribute.getTransformer() != null);
        if ((expression ? containerMapping.getAttributeMappings(session.getProgressMonitor()) : instants).stream()
            .anyMatch(attribute -> reader.isSessionTime(attribute.getSource()))
        ) {
            sourceZone = reader.readZone(session);
        }
    }

    private static boolean isSessionTime(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type) {
        DBDSessionZone.Reader reader = DBUtils.getAdapter(DBDSessionZone.Reader.class, dataSource);
        return reader != null && reader.isSessionTime(type);
    }

    private static boolean isInstantColumn(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type) {
        return DBUtils.findValueHandler(dataSource, type) instanceof DBDInstantValueHandler handler
            && handler.getTextZone(type, ZoneOffset.UTC) != null;
    }

    /**
     * The instant of a cell with a wall time of the session. The app's zone would make another one of it.
     *
     * @return the value itself if it is the instant already, or no time
     */
    @NotNull
    private Object getSourceInstant(
        @NotNull DBDAttributeBinding sourceAttr,
        boolean targetSessionTime,
        @NotNull DBCResultSet resultSet,
        @NotNull Object value
    ) {
        LocalDateTime sessionTime = sourceZone.readTime(resultSet, sourceAttr.getOrdinalPosition(), value);
        if (sessionTime == null || !targetSessionTime && value instanceof Timestamp timestamp
            && sourceZone.toSessionTime(timestamp.toInstant()).equals(sessionTime)
        ) {
            return value;
        }
        return sourceZone.toInstant(sessionTime);
    }

    private static boolean isInstant(@NotNull DBDAttributeBinding sourceAttr, @Nullable Object value) {
        return value instanceof OffsetDateTime || value instanceof ZonedDateTime
            || value instanceof Timestamp && sourceAttr.getValueHandler() instanceof DBDInstantValueHandler handler
            && handler.getInstantText(sourceAttr, value) != null;
    }

    /**
     * What the session of the target takes for an instant, after a transformer has seen the time itself.
     */
    @Nullable
    private Object getSessionTime(@NotNull ColumnMapping column, @Nullable Object value) throws DBCException {
        OffsetDateTime instant = switch (value) {
            case OffsetDateTime time -> time;
            case ZonedDateTime time -> time.toOffsetDateTime();
            case Timestamp time -> DateTimeDataFormatter.toOffsetDateTime(time);
            case null, default -> null;
        };
        if (instant == null) {
            return value;
        }
        if (targetZone == null) {
            targetZone = DBUtils.getAdapter(DBDSessionZone.Reader.class, targetContext.getDataSource()).readZone(targetSession);
        }
        String text = targetZone.toServerText(instant);
        return text != null ? text : refuseNumber(
            column,
            targetAttributes.get(column.targetIndex),
            DateTimeDataFormatter.toInstantText(instant),
            DTMessages.database_transfer_consumer_repeated_time);
    }

    /**
     * The instant of a time without an offset, for a column of instants. The servers read such a text in different zones.
     *
     * @param file whether a LocalDateTime is the text of a file, not the value of a column without a zone
     * @return the value itself if it is no such time
     */
    @Nullable
    private Object getInstant(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType,
        @Nullable Object value,
        boolean file
    ) throws DBCException {
        LocalDateTime wallTime = value instanceof String text ? InstantReader.readWallTime(text)
            : file && value instanceof LocalDateTime dateTime ? dateTime : null;
        if (wallTime == null) {
            return value;
        }
        OffsetDateTime instant = ((DBDInstantValueHandler) column.targetValueHandler).toInstant(wallTime, column.textZone);
        if (instant != null) {
            return instant;
        }
        String text = DateTimeDataFormatter.toText(value);
        DBCException error = InstantReader.getMissingTimeError(text, targetType, column.textZone);
        if (bulkLoadManager != null) {
            throw error;
        }
        return new RefusedValue(text, error);
    }

    /**
     * A text of a database column goes into a binary column as its bytes. The value handlers take a text for one that the user
     * typed in the grid, and SQL Server and Oracle read that as hexadecimal digits. A file has its bytes as text too.
     *
     * @return the bytes, or the value itself where no text goes into a binary column
     */
    @Nullable
    private Object getTextBytes(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType, @Nullable Object value) throws DBCException {
        if (!takesTextBytes(column, targetType)) {
            return value;
        }
        if (value instanceof String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        if (value instanceof DBDContent content && !content.isNull() && content.getDataSource() == targetSession.getDataSource()
            && ContentUtils.isTextContent(content)
        ) {
            // The value handler moves the data of another data source into content of the target type, but keeps that of its own
            try {
                DBDContent bytes = (DBDContent) column.targetValueHandler.getValueFromObject(targetSession, targetType, null, false, false);
                moveContents(content, bytes);
                return bytes;
            } catch (DBCException | RuntimeException e) {
                return refuseValue(column, value, e);
            }
        }
        return value;
    }

    private void moveContents(@NotNull DBDContent source, @NotNull DBDContent target) throws DBCException {
        try {
            target.updateContents(targetSession.getProgressMonitor(), source.getContents(targetSession.getProgressMonitor()));
        } catch (DBException e) {
            throw new DBCException("Error reading a value for a column of another type", e);
        }
    }

    /**
     * The other way round: bytes that a handler left as bytes, of the target's own data source or an array of them, as the text
     * that a text column gets from the contents of another data source. Sent as bytes, the server makes a text of them by rules of
     * its own (Oracle, a BLOB into a CLOB column).
     *
     * @return the value itself if the column takes no text
     */
    @NotNull
    private DBDContent getBytesText(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType,
        @NotNull DBDContent value
    ) throws DBCException {
        if (isBinaryValue(value) && column.targetValueHandler instanceof DBDContentValueHandler
            && column.targetValueHandler.getValueFromObject(targetSession, targetType, null, false, false) instanceof DBDContent text
            && ContentUtils.isTextContent(text)
        ) {
            moveContents(value, text);
            return text;
        }
        return value;
    }

    /**
     * The driver of MariaDB does not name the type VECTOR in a result, only the column of the source table does.
     *
     * @return the name of the source type if its bytes are never a text, and the target is no column of such a type itself
     */
    @Nullable
    private static String getBinaryForm(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType) {
        if (isBinaryForm(targetType)) {
            return null;
        }
        if (isBinaryForm(column.sourceAttr)) {
            return column.sourceAttr.getTypeName();
        }
        DBSAttributeBase source = column.targetAttr.getSource();
        return source != null && isBinaryForm(source) ? source.getTypeName() : null;
    }

    /**
     * Whether the bytes of a type are a form of the server's own: a path, a shape, a counter or numbers. The columns of all other
     * binary types can hold the bytes of a text.
     */
    private static boolean isBinaryForm(@NotNull DBSTypedObject type) {
        String name = CommonUtils.notEmpty(type.getTypeName()).toLowerCase(Locale.ENGLISH);
        return FORMED_BINARY_TYPES.contains(name) || name.equals(VECTOR_TYPE) || ROW_VERSION_TYPES.contains(name) && isBinary(type);
    }

    private static boolean isBinaryValue(@Nullable Object value) {
        return value instanceof byte[]
            || value instanceof DBDContent content && !content.isNull() && !ContentUtils.isTextContent(content);
    }

    /**
     * Whether a binary value became a text that doesn't have its bytes. The value handlers read the bytes as text and put U+FFFD in
     * place of those that are none, without an error. A text that has this character is compared: it can be in the bytes too.
     * The bytes of some types are never a text, even if they can be read as one.
     */
    private boolean isDamagedText(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType,
        @Nullable Object source,
        @Nullable Object target
    ) throws DBCException {
        if (!isBinaryValue(source) || !(target instanceof String || target instanceof DBDContent content
            && !content.isNull() && ContentUtils.isTextContent(content))
        ) {
            return false;
        }
        if (getBinaryForm(column, targetType) != null) {
            return true;
        }
        try {
            try (Reader text = openText(target)) {
                int character;
                do {
                    character = text.read();
                } while (character >= 0 && character != REPLACEMENT_CHARACTER);
                if (character < 0) {
                    return false;
                }
            }
            try (Reader text = openText(target);
                 Reader bytes = new BufferedReader(new InputStreamReader(openBytes(source), StandardCharsets.UTF_8.newDecoder()))
            ) {
                int character;
                do {
                    character = text.read();
                    if (character != bytes.read()) {
                        return true;
                    }
                } while (character >= 0);
                return false;
            }
        } catch (CharacterCodingException e) {
            return true;
        } catch (IOException e) {
            throw new DBCException("Error reading the binary value for a text column", e);
        }
    }

    @NotNull
    private Reader openText(@NotNull Object value) throws DBCException, IOException {
        return new BufferedReader(value instanceof DBDContent content
            ? getStorage(content).getContentReader()
            : new StringReader((String) value));
    }

    @NotNull
    private InputStream openBytes(@NotNull Object value) throws DBCException, IOException {
        return value instanceof DBDContent content
            ? getStorage(content).getContentStream()
            : new ByteArrayInputStream((byte[]) value);
    }

    @NotNull
    private DBDContentStorage getStorage(@NotNull DBDContent content) throws DBCException {
        DBDContentStorage storage = content.getContents(targetSession.getProgressMonitor());
        if (storage == null) {
            throw new DBCException("Can't read the contents of a binary value");
        }
        return storage;
    }

    /**
     * A binary value that is no text: a text in another encoding too, because nothing tells which one it is.
     */
    @NotNull
    private RefusedValue refuseDamagedText(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType
    ) throws DBCException {
        String binaryForm = getBinaryForm(column, targetType);
        DBCException error = new DBCException(NLS.bind(
            binaryForm == null
                ? DTMessages.database_transfer_consumer_bytes_not_text
                : DTMessages.database_transfer_consumer_type_not_text,
            new Object[]{String.valueOf(rowsExported + 1), column.targetAttr.getTargetName(), targetType.getFullTypeName(), binaryForm}));
        if (bulkLoadManager != null) {
            // A bulk load binds nothing
            throw error;
        }
        return new RefusedValue("[" + column.sourceAttr.getTypeName() + "]", error);
    }

    /**
     * The driver of SQLite names the type of an expression after the value in the first row. A later row can have a text or a
     * number that a column of that type stores as another one.
     */
    @Nullable
    private Object refuseInexactValue(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType, @Nullable Object value) throws DBCException {
        String text;
        if (targetType.getDataKind() != DBPDataKind.NUMERIC) {
            // Texts take every number as its text
            return value;
        } else if (value instanceof String string) {
            // Also one that looks like a number: 007 would become 7
            text = "'" + CommonUtils.truncateString(string, MAX_REFUSED_TEXT_LENGTH) + "'"; //$NON-NLS-1$ //$NON-NLS-2$
        } else if (value instanceof Number number && !isHeldExactly(number, targetType)) {
            text = number.toString();
        } else {
            return value;
        }
        return refuseNumber(column, targetType, text, DTMessages.database_transfer_consumer_first_row_type);
    }

    /**
     * SQL Server makes 0.100000000000000006 of the double 0.1, and refuses a literal of more than 38 digits.
     */
    @Nullable
    private static Object roundNumber(@NotNull DBSTypedObject targetType, @Nullable Object value) {
        Object number = value instanceof Double ? new BigDecimal(value.toString()) : value;
        int scale = CommonUtils.toInt(targetType.getScale());
        return number instanceof BigDecimal decimal && decimal.scale() > scale ? decimal.setScale(scale, RoundingMode.HALF_UP) : number;
    }

    @NotNull
    private RefusedValue refuseNumber(
        @NotNull ColumnMapping column,
        @NotNull DBSTypedObject targetType,
        @NotNull String text,
        @NotNull String message
    ) throws DBCException {
        DBCException error = new DBCException(NLS.bind(message, new Object[]{
            String.valueOf(rowsExported + 1), column.targetAttr.getTargetName(), targetType.getFullTypeName(), text}));
        if (bulkLoadManager != null) {
            // A bulk load binds nothing
            throw error;
        }
        return new RefusedValue(text, error);
    }

    /**
     * Without this the value handler cuts 2.7 to 2 and Oracle rounds it to 3, both without an error. NaN, Infinity and numbers that
     * are too large are refused later.
     */
    @Nullable
    private Object refuseFraction(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType, @Nullable Object value) throws DBCException {
        if (!column.wholeNumbers) {
            return value;
        }
        boolean isText = value instanceof String;
        Object number;
        try {
            number = isText ? column.targetValueHandler.getValueFromObject(targetSession, targetType, value, false, false) : value;
        } catch (DBCException | RuntimeException e) {
            return refuseValue(column, value, e);
        }
        if (number instanceof DBDCollection collection) {
            Number element = WholeNumberColumns.findFraction(collection);
            return element == null ? value
                : refuseNumber(column, targetType, element.toString(), DTMessages.database_transfer_consumer_whole_number);
        }
        boolean fraction;
        if (number instanceof Double || number instanceof Float) {
            double floating = ((Number) number).doubleValue();
            // For whole numbers a text becomes a double only if it has a fraction, also one that a double can't keep, or is too large
            fraction = Math.abs(floating) < Long.MAX_VALUE && (isText || WholeNumberColumns.hasFraction((Number) number));
        } else {
            fraction = number instanceof Number exact && WholeNumberColumns.hasFraction(exact);
        }
        if (fraction) {
            return refuseNumber(
                column,
                targetType,
                CommonUtils.truncateString(value.toString(), MAX_REFUSED_TEXT_LENGTH),
                DTMessages.database_transfer_consumer_whole_number);
        }
        if (bulkLoadManager != null && number instanceof Number whole && Math.abs(whole.doubleValue()) < Long.MAX_VALUE) {
            // A bulk load sends texts, and the server refuses 2.0 for an INT
            return whole.longValue();
        }
        return value;
    }

    private static boolean isHeldExactly(@NotNull Number number, @NotNull DBSTypedObject type) {
        if (DBStructUtils.isDecimalFloat(type)) {
            return true;
        }
        boolean floating = switch (type.getTypeID()) {
            case Types.REAL, Types.FLOAT, Types.DOUBLE -> true;
            default -> false;
        };
        if (number instanceof Double value) {
            if (floating) {
                return true;
            } else if (value.isInfinite() || value.isNaN()) {
                return false;
            }
        }
        BigDecimal exact = new BigDecimal(number.toString());
        if (floating) {
            return type.getTypeID() == Types.FLOAT && CommonUtils.toInt(type.getPrecision()) > DOUBLE_BINARY_PRECISION
                || new BigDecimal(exact.doubleValue()).compareTo(exact) == 0;
        }
        int scale = switch (type.getTypeID()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> 0;
            default -> CommonUtils.toInt(type.getScale(), Integer.MAX_VALUE);
        };
        return exact.stripTrailingZeros().scale() <= scale;
    }

    /**
     * A binary column whose bytes the value handler takes as they are. The types of FORMED_BINARY_TYPES have a form of their own.
     */
    private static boolean takesTextBytes(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType) {
        return !isBinary(column.sourceAttr) && takesBytes(targetType, column.targetValueHandler);
    }

    private static boolean takesBytes(@NotNull DBSTypedObject type, @Nullable DBDValueHandler valueHandler) {
        return isBinary(type)
            && valueHandler instanceof DBDContentValueHandler
            && !FORMED_BINARY_TYPES.contains(CommonUtils.notEmpty(type.getTypeName()).toLowerCase(Locale.ENGLISH));
    }

    /**
     * The binary target column of a column of a file, known before the target is created or emptied.
     *
     * @return null if the texts of the source column don't become bytes, or if the type of the new column is not known yet
     */
    @Nullable
    public BinaryColumn findBinaryColumn(@NotNull DBRProgressMonitor monitor, @NotNull DBSAttributeBase sourceAttr) throws DBException {
        DatabaseMappingAttribute mapping = containerMapping == null ? null : containerMapping.getAttributeMapping(sourceAttr);
        DBSObjectContainer container = settings == null ? null : settings.getContainer();
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (mapping == null || !mapping.getMappingType().isValid() || dataSource == null) {
            return null;
        }
        DBSTypedObject type = mapping.getMappingType() == DatabaseMappingType.existing ? mapping.getTarget()
            : DBUtils.resolveDataType(monitor, dataSource, SQLUtils.stripColumnTypeModifiers(mapping.getTargetType(dataSource, false)));
        return type != null && takesBytes(type, DBUtils.findValueHandler(dataSource, type))
            ? new BinaryColumn(mapping.getTargetName(), type) : null;
    }

    /**
     * @param type the column, or the type of a column that is created later
     */
    public record BinaryColumn(@NotNull String name, @NotNull DBSTypedObject type) {
    }

    @NotNull
    private Object getFileBytes(@NotNull ColumnMapping column, @NotNull DBSTypedObject targetType, @NotNull String text) throws DBCException {
        BinaryTextFormat format = binaryTextFormat != null || BinaryTextFormat.getMarkedDigits(text) == null
            ? binaryTextFormat
            : BinaryTextFormat.HEX;
        if (format == null) {
            if (text.isEmpty()) {
                return text;
            }
            // Only where the import could not tell it before the load (DataImporterCSV.checkImport)
            DBCException error = BinaryTextFormat.getUnmarkedError(rowsExported + 1, column.targetAttr.getTargetName(), targetType, text);
            if (bulkLoadManager != null) {
                throw error;
            }
            return new RefusedValue(text, error);
        }
        try {
            return format.toBytes(text);
        } catch (IllegalArgumentException e) {
            DBCException error = new DBCException(DBValueFormatting.getNotBoundError(text, targetType).getMessage() + ". " + //$NON-NLS-1$
                NLS.bind(DTMessages.database_transfer_consumer_binary_text_refused, format.getId(), e.getMessage()), e);
            if (bulkLoadManager != null) {
                // A bulk load binds nothing
                throw error;
            }
            return new RefusedValue(text, error);
        }
    }

    /**
     * How the source file writes binary values; null when its settings don't say it.
     */
    public void setBinaryTextFormat(@Nullable BinaryTextFormat binaryTextFormat) {
        this.binaryTextFormat = binaryTextFormat;
    }

    /**
     * SQL Server gives its uniqueidentifier, whose values are texts, the number of a binary type.
     */
    private static boolean isBinary(@NotNull DBSTypedObject type) {
        return switch (type.getDataKind()) {
            case BINARY -> true;
            case CONTENT -> switch (type.getTypeID()) {
                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> true;
                default -> false;
            };
            default -> false;
        };
    }

    private static boolean isPlainValue(@NotNull DBSTypedObject type) {
        return switch (type.getDataKind()) {
            case NUMERIC, BOOLEAN, DATETIME -> true;
            default -> false;
        };
    }

    /**
     * The value handlers of numbers, truth values and dates read texts but no long values, so the text is read here for all of
     * them. A text too long to be such a value is refused by its length, without reading it where the driver tells the length.
     */
    @Nullable
    private static String readLongText(
        @NotNull DBCSession session,
        @NotNull DBDContent content,
        @NotNull DBSTypedObject targetType
    ) throws DBCException {
        if (content.isNull()) {
            return null;
        }
        if (ContentUtils.isTextContent(content) && content.getContentLength() <= MAX_LONG_TEXT_LENGTH) {
            String text = ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
            if (text == null || text.length() <= MAX_LONG_TEXT_LENGTH) {
                return text;
            }
        }
        throw DBValueFormatting.getNotBoundError(content, targetType);
    }

    /**
     * PostgreSQL reports its bit strings as NUMERIC. Its value handler tells them, also for a domain, which has a name of its
     * own. A single bit is a number, except PostgreSQL's.
     */
    private static boolean isBitString(@NotNull DBSTypedObject type, @NotNull DBDValueHandler handler) {
        if (handler instanceof DBDBitStringValueHandler) {
            return true;
        }
        if (type.getTypeID() == Types.BIT) {
            return CommonUtils.toInt(type.getPrecision()) != 1;
        }
        String typeName = SQLUtils.stripColumnTypeModifiers(CommonUtils.notEmpty(type.getTypeName())).toLowerCase(Locale.ENGLISH);
        return BIT_STRING_TYPES.contains(typeName);
    }

    /**
     * Bits travel as text of 0 and 1, and the value handler of a numeric column would take that for a decimal number. Only the
     * source column tells that they are bits, so they are made a number here.
     *
     * @return the unsigned number, or the text itself for a column that is no number
     */
    @NotNull
    private Object getNumberOfBits(
        @NotNull ColumnMapping column,
        @NotNull String bits,
        @NotNull DBSTypedObject targetType
    ) throws DBCException {
        boolean truthValue = targetType.getDataKind() == DBPDataKind.BOOLEAN || targetType.getTypeID() == Types.BIT;
        if (!truthValue && targetType.getDataKind() != DBPDataKind.NUMERIC || !BIT_STRING.matcher(bits).matches()) {
            return bits;
        }
        BigInteger number = new BigInteger(bits, 2);
        if (truthValue && number.bitLength() > 1) {
            return refuseValue(column, bits, DBValueFormatting.getOutOfRangeError(bits, column.targetAttr.getTargetName(), targetType));
        }
        return number.bitLength() < Long.SIZE ? (Object) number.longValue() : new BigDecimal(number);
    }

    private void insertBatch(boolean force) throws DBCException {
        if (isPreview || targetSession.getProgressMonitor().isCanceled()) {
            return;
        }
        boolean ignoreDuplicateRowsErrors = settings.isIgnoreDuplicateRows();
        boolean needCommit = force || ignoreDuplicateRowsErrors || ((rowsExported % settings.getCommitAfterRows()) == 0);
        // Do commit action in these cases:
        // 1. This is the end of the insert operation (fetchEnd)
        // 2. ignoreDuplicateRowsErrors option is enabled - that means, what we do not have batches, only single rows, and we can loose inserted rows without commit in some databases like PG
        // 3. We approached the amount of rows selected for commenting

        if (bulkLoadManager != null) {
            if (needCommit) {
                bulkLoadManager.flushRows(targetSession);
            }
            return;
        } else {
            boolean disableUsingBatches = settings.isDisableUsingBatches();
            if ((needCommit || disableUsingBatches) && executeBatch != null) {
                if (DBFetchProgress.monitorFetchProgress(rowsExported)) {
                    targetSession.getProgressMonitor().subTask("Insert rows (" + rowsExported + ")");
                }

                Map<String, Object> options = new HashMap<>();
                options.put(DBSDataManipulator.OPTION_DISABLE_BATCHES, disableUsingBatches);
                options.put(DBSDataManipulator.OPTION_MULTI_INSERT_BATCH_SIZE, settings.getMultiRowInsertBatch());
                options.put(DBSDataManipulator.OPTION_WRITE_NULLS, true);
                options.put(DBSDataManipulator.OPTION_SKIP_BIND_VALUES, settings.isSkipBindValues());

                boolean onDuplicateKeyCaseOn = settings.getOnDuplicateKeyInsertMethodId() != null &&
                    !settings.getOnDuplicateKeyInsertMethodId().equals(DBSDataManipulator.INSERT_NONE_METHOD);
                if (onDuplicateKeyCaseOn) {
                    String insertMethodId = settings.getOnDuplicateKeyInsertMethodId();
                    if (!CommonUtils.isEmpty(insertMethodId)) {
                        SQLDialectInsertReplaceMethod insertReplaceMethod =
                            DBWorkbench.getPlatform().getSQLDialectRegistry().getInsertReplaceMethod(insertMethodId);
                        if (insertReplaceMethod != null) {
                            try {
                                DBDInsertReplaceMethod insertMethod = insertReplaceMethod.createInsertMethod();
                                options.put(DBSDataManipulator.OPTION_INSERT_REPLACE_METHOD, insertMethod);
                            } catch (DBException e) {
                                log.debug("Can't get insert replace method", e);
                            }
                        }
                    }
                }

                // Whether the rows of a failed execution stay in an open transaction (that the recovery would roll back)
                DBCTransactionManager loadTxnManager = DBUtils.getTransactionManager(targetSession.getExecutionContext());
                boolean manualCommit = loadTxnManager != null && loadTxnManager.isSupportsTransactions() && !loadTxnManager.isAutoCommit();
                boolean retryInsert;
                do {
                    retryInsert = false;
                    // Set before the last try (manual commit): rolling back to it undoes that try only
                    DBCSavepoint[] savepoint = {null};
                    // None after a skip of the last rows: nothing is sent then, and MySQL begins no transaction
                    boolean sending = executeBatch.getRowCount() > 0;
                    long rowsLeftOut = statistics.getRowsLeftOut();
                    try {
                        if (manualCommit && !truncateUncommitted && !executedUncommitted) {
                            // The load transaction holds nothing but this execution's rows: a recovery that rolls it back
                            // or reconnects (the server ended it with the session) loses nothing else, and the next try
                            // runs the whole execution again
                            int[] tries = {0};
                            DBExecUtils.tryExecuteRecover(targetSession, targetSession.getDataSource(), param -> {
                                if (tries[0]++ > 0) {
                                    // The recovery rolled back or reconnected: the rows the failed try executed are gone
                                    executeBatch.restoreAppliedRows();
                                }
                                executeInsert(loadTxnManager, savepoint, options);
                            });
                        } else {
                            // No automatic recovery. Without a transaction a failed execution may have written part of
                            // its rows, which a repeat would write twice; with earlier rows or the emptying of the table in
                            // the transaction, a reconnect would lose them
                            executeInsert(manualCommit ? loadTxnManager : null, savepoint, options);
                        }
                        if (manualCommit && sending) {
                            executedUncommitted = true;
                        }
                        if (numbers != null) {
                            numbers.executed(!statistics.isRowsLeftOutPartial() && statistics.getRowsLeftOut() == rowsLeftOut);
                            if (!manualCommit) {
                                numbers.committed();
                            }
                        }
                    } catch (Throwable e) {
                        if (!manualCommit) {
                            // The rows executed before the failure stay, whatever comes next
                            statistics.accumulate(executeBatch.takeAppliedStatistics());
                        }
                        if (targetSession.getProgressMonitor().isCanceled()) {
                            endInsertHold();
                            if (DBExecUtils.isCanceledByUser(targetSession.getProgressMonitor(), targetSession.getDataSource(), e)) {
                                // The user canceled the transfer and with it the running statement: not an error to ask about.
                                // The load transaction is rolled back and told when the consumer closes
                                log.debug("Insert canceled: " + e.getMessage());
                                String inDoubt = manualCommit ? null : describeInDoubt(e);
                                if (inDoubt != null) {
                                    DBWorkbench.getPlatformUI().showWarningNotification(
                                        DTMessages.database_transfer_consumer_in_doubt_canceled_title, inDoubt);
                                }
                                break;
                            }
                            // The transfer ends with this error; nobody is asked whether to go on with a canceled one
                            if (!manualCommit) {
                                stopWhenOutcomeUnknown(e);
                            }
                            insertStopped = true;
                            throw new DBCException("Can't insert row", e);
                        }
                        if (manualCommit) {
                            try {
                                keepLoadTransaction(loadTxnManager, savepoint[0], e);
                            } finally {
                                endInsertHold();
                            }
                            // Without a savepoint the rows executed before the failure stay in the transaction
                            statistics.accumulate(executeBatch.takeAppliedStatistics());
                        } else {
                            stopWhenOutcomeUnknown(e);
                        }
                        // After a skip the rows that follow the failed ones are inserted at once: left in the batch, the
                        // last execution's were dropped when the batch closed
                        if (ignoreDuplicateRowsErrors && (e.getCause() instanceof SQLException)) {
                            DBPErrorAssistant.ErrorType errorType = DBExecUtils.discoverErrorType(targetSession.getDataSource(), e.getCause());
                            if (errorType == DBPErrorAssistant.ErrorType.UNIQUE_KEY_VIOLATION) {
                                duplicateRowsSkipped += executeBatch.getFailedRowCount();
                                skipFailedRows();
                                retryInsert = true;
                                continue;
                            }
                        }
                        log.error("Error inserting row", e);
                        if (ignoreErrors) {
                            skipFailedRows();
                            retryInsert = true;
                            continue;
                        }
                        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
                            insertStopped = true;
                            if (e instanceof DBCException dbe) {
                                throw dbe;
                            }
                            throw new DBCException(e.getMessage(), e);
                        }
                        String message;
                        if (disableUsingBatches) {
                            message = DTMessages.database_transfer_consumer_task_error_occurred_during_data_load;
                        } else {
                            message = DTMessages.database_transfer_consumer_task_error_occurred_during_batch_insert;
                        }
                        DBPPlatformUI.UserResponse response = DBWorkbench.getPlatformUI().showErrorStopRetryIgnore(message, e, true);
                        retryInsert = switch (response) {
                            case STOP -> {
                                insertStopped = true;
                                throw new DBCException("Can't insert row", e);
                            }
                            case RETRY -> {
                                // Safe here: a failed execution whose outcome is unknown stopped the load above. The
                                // user's Retry may reconnect even after a recovery of this read failed
                                DBExecUtils.allowRecoveryAgain();
                                yield true;
                            }
                            case IGNORE -> {
                                skipFailedRows();
                                yield true;
                            }
                            case IGNORE_ALL -> {
                                ignoreErrors = true;
                                skipFailedRows();
                                yield true;
                            }
                            default -> retryInsert;
                        };
                    }
                } while (retryInsert);
            }
        }
        if (needCommit) {
            commitLoad();
        }
    }

    private void commitLoad() throws DBCException {
        if (settings.isUseTransactions() && !targetSession.getProgressMonitor().isCanceled()) {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(targetSession.getExecutionContext());
            if (txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit()) {
                targetSession.getProgressMonitor().subTask("Commit changes");
                try {
                    txnManager.commit(targetSession);
                } catch (DBCException e) {
                    // A commit cut off by a lost connection may or may not have been done
                    stopWhenOutcomeUnknown(e, rowsCommitted + 1, rowsSkippedCommitted);
                    throw e;
                }
                if (numbers != null) {
                    numbers.committed();
                }
                resetUncommitted();
            }
        }
    }

    private void executeInsert(
        @Nullable DBCTransactionManager txnManager,
        @NotNull DBCSavepoint[] savepoint,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (txnManager != null) {
            holdInsert(txnManager);
        }
        savepoint[0] = txnManager != null ? setInsertSavepoint(txnManager) : null;
        try {
            statistics.accumulate(executeBatch.execute(targetSession, options));
        } catch (Throwable e) {
            if (DBExecUtils.discoverErrorType(targetSession.getDataSource(), e) == DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
                // Nothing is left to roll back, and the recovery connects again
                endInsertHold();
            }
            throw e;
        }
        if (txnManager != null) {
            releaseInsertSavepoint(txnManager, savepoint[0]);
        }
        savepoint[0] = null;
        endInsertHold();
    }

    /**
     * Keeps the statements of other sessions waiting while an insert savepoint is set, as they wait for the insert itself: the
     * rollback to it would undo them too. A load in its own connection shares it with nobody.
     */
    private void holdInsert(@NotNull DBCTransactionManager txnManager) throws DBCException {
        endInsertHold();
        if (!useIsolatedConnection) {
            insertHold = txnManager.holdConnection(targetSession);
        }
    }

    private void endInsertHold() {
        if (insertHold != null) {
            insertHold.close();
            insertHold = null;
        }
    }

    private void skipFailedRows() {
        rowsSkipped += executeBatch.getFailedRowCount();
        if (numbers != null) {
            numbers.skipped(executeBatch.getAppliedRowCount(), executeBatch.getFailedRowCount());
        }
        executeBatch.skipFailedRows();
    }

    // After a commit, or after the rollback was told
    private void resetUncommitted() {
        truncateUncommitted = false;
        executedUncommitted = false;
        rowsCommitted = rowsExported;
        rowsSkippedCommitted = rowsSkipped;
    }

    /**
     * After a failed insert execution without a transaction to undo it (auto-commit, or a database without
     * transactions). When the outcome of rows is unknown the load stops here: Retry, Skip and the automatic recovery
     * would send them again or leave them out without a word.
     *
     * @throws DBCException with the rows written for certain and the rows in doubt: the load stops
     */
    private void stopWhenOutcomeUnknown(@NotNull Throwable error) throws DBCException {
        String inDoubt = describeInDoubt(error);
        if (inDoubt != null) {
            throw stopInDoubt(inDoubt, error);
        }
    }

    /**
     * The rows whose outcome is unknown after a failed insert execution without a transaction to undo it, as told to the
     * user. Unknown are the rows of the failing statement when its answer never came (a lost connection; a cancel or a
     * timeout that the driver itself reports: the server may have run it), or when it carried several rows (a JDBC batch, a
     * multi-row INSERT: drivers and servers go on after a failed row, or commit a batch in parts). An error the database
     * reported for a statement with one row means that row is not written.
     *
     * @return null when no row is in doubt
     */
    @Nullable
    private String describeInDoubt(@NotNull Throwable error) {
        int failed = executeBatch.getFailedRowCount();
        if (failed == 0) {
            return null;
        }
        String reason;
        if (DBExecUtils.discoverErrorType(targetSession.getDataSource(), error) == DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
            reason = DTMessages.database_transfer_consumer_in_doubt_lost;
        } else if (DBExecUtils.isStatementAnswerLost(targetSession.getDataSource(), error)) {
            reason = DTMessages.database_transfer_consumer_in_doubt_no_answer;
        } else if (failed > 1) {
            reason = DTMessages.database_transfer_consumer_in_doubt_batch;
        } else {
            return null;
        }
        // The held rows are the last ones read; the failed ones follow those the execution already wrote
        long firstInDoubt = rowsExported - executeBatch.getRowCount() + executeBatch.getAppliedRowCount() + 1;
        return describeInDoubt(reason, firstInDoubt, firstInDoubt + failed - 1, failed, rowsSkipped, false, error);
    }

    /**
     * A commit or a bulk load (that writes and commits all its rows at once) failed: when the connection was lost, it is
     * not known whether the rows from {@code firstRow} on were committed, nor the emptying of the table when it was not
     * committed before. The load stops and says so; the consumer's close does not tell them as rolled back.
     *
     * @param skippedBefore rows the user skipped before {@code firstRow}
     * @throws DBCException with the rows written for certain and the rows in doubt
     */
    private void stopWhenOutcomeUnknown(@NotNull Throwable error, long firstRow, long skippedBefore) throws DBCException {
        boolean commitUnanswered = error instanceof DBCUnansweredCommitException;
        if (!commitUnanswered
            && DBExecUtils.discoverErrorType(targetSession.getDataSource(), error) != DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
            return;
        }
        boolean truncateInDoubt = truncateUncommitted;
        // Not to be told as rolled back when the consumer closes: whether they were committed is not known
        resetUncommitted();
        if (firstRow > rowsExported) {
            // No rows to name: the caller's error tells
            return;
        }
        Throwable reported = commitUnanswered && error.getCause() != null ? error.getCause() : error;
        throw stopInDoubt(describeInDoubt(DTMessages.database_transfer_consumer_in_doubt_lost, firstRow, rowsExported,
            rowsExported - firstRow + 1 - (rowsSkipped - skippedBefore), skippedBefore, truncateInDoubt, reported), reported);
    }

    @NotNull
    private String describeInDoubt(
        @NotNull String reason,
        long firstRow,
        long lastRow,
        long rowsInDoubt,
        long skippedBefore,
        boolean truncateInDoubt,
        @NotNull Throwable error
    ) {
        return NLS.bind(DTMessages.database_transfer_consumer_in_doubt, new Object[]{
            reason, getTargetName(), firstRow - 1 - skippedBefore, firstRow, lastRow, rowsInDoubt,
            truncateInDoubt ? " " + DTMessages.database_transfer_consumer_in_doubt_truncate : "", error.getMessage()}); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private DBCException stopInDoubt(@NotNull String message, @NotNull Throwable error) {
        insertStopped = true;
        log.error(message);
        return stopException(message, error);
    }

    /**
     * The error that stops the load. Its message already carries the error's text; the error is kept as suppressed, not
     * as the cause: the progress table shows the deepest cause's message, and no recovery around the load may read
     * this as a lost connection.
     */
    @NotNull
    static DBCException stopException(@NotNull String message, @NotNull Throwable error) {
        DBCException stop = new DBCException(message);
        stop.addSuppressed(error);
        return stop;
    }

    /**
     * Whether the rows are kept by a bulk loader, to be sent when the read ends ({@link #fetchEnd}).
     */
    boolean isBulkLoad() {
        return bulkLoadManager != null;
    }

    /**
     * The producer read its source to the end, and {@link #fetchEnd} comes next. That call comes after a failed read too, and
     * without rows nothing else tells the two apart: only a source that was read empties its target for good.
     */
    public void sourceRead() {
        sourceRead = true;
    }

    /**
     * Stops the load after a source that could not be read to its end, or after any error of a bulk load: the rows held are not
     * inserted any more, and those not committed yet are rolled back when the consumer closes, as after a failed insert.
     *
     * @param message what went wrong
     * @return the error, saying which rows of this run stay in the table and whether it stays emptied
     */
    @NotNull
    public DBCException stopLoad(@NotNull String message, @NotNull Throwable error) throws DBCException {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(targetSession.getExecutionContext());
        boolean committedAtOnce = txnManager == null || !txnManager.isSupportsTransactions() || txnManager.isAutoCommit();
        boolean writtenAtOnce = bulkLoadManager == null && committedAtOnce;
        long lastRow = writtenAtOnce ? rowsExported - executeBatch.getRowCount() : rowsCommitted;
        long rowsKept = lastRow - (writtenAtOnce ? rowsSkipped : rowsSkippedCommitted);
        insertStopped = true;
        String kept = rowsKept == 0
            ? NLS.bind(DTMessages.database_transfer_consumer_no_rows_kept, getTargetName())
            : NLS.bind(DTMessages.database_transfer_consumer_rows_kept, new Object[]{rowsKept, getTargetName(), lastRow});
        if (truncated && (committedAtOnce || !truncateUncommitted)) {
            kept += " " + DTMessages.database_transfer_consumer_truncate_kept; //$NON-NLS-1$
        }
        return stopException((message.endsWith(".") ? message : message + ".") + " " + kept, error); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * A savepoint before an insert execution of a manual-commit load, or null when the server or the driver has none. The driver is
     * asked by trying, as result set saves and the transfer producer do: {@code supportsSavepoints()} of JDBC data sources
     * is always false (upstream). The column value read ({@code SQLQueryColumnValues}) does not ask it either: it tries a
     * savepoint only when the transaction holds something to lose, and otherwise reads without one and rolls the whole
     * transaction back at its end.
     */
    @Nullable
    private DBCSavepoint setInsertSavepoint(@NotNull DBCTransactionManager txnManager) {
        if (savepointUnsupported || !SessionSavepoints.isSupported(targetSession.getDataSource())) {
            return null;
        }
        try {
            return txnManager.setSavepoint(targetSession.getProgressMonitor(), null);
        } catch (Throwable e) {
            // A lost connection says nothing about the driver; the execution fails too and the recovery reconnects
            if (DBExecUtils.discoverErrorType(targetSession.getDataSource(), e) != DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
                savepointUnsupported = true;
            }
            log.debug("Can't set a savepoint before the insert: " + e.getMessage());
            return null;
        }
    }

    private void releaseInsertSavepoint(@NotNull DBCTransactionManager txnManager, @Nullable DBCSavepoint savepoint) {
        if (savepoint == null || savepointReleaseUnsupported) {
            return;
        }
        try {
            txnManager.releaseSavepoint(targetSession.getProgressMonitor(), savepoint);
        } catch (Throwable e) {
            savepointReleaseUnsupported = true;
            log.debug("Can't release the savepoint of the insert: " + e.getMessage());
        }
    }

    /**
     * Whether the database says that the load session is in no transaction: an error ended it, none has begun, or the last
     * statement committed itself (TRUNCATE in MySQL and Oracle). False when the database can't be asked.
     */
    private boolean hasNoTransaction() {
        DBCServerTransaction server = targetSession.getExecutionContext() instanceof DBCTransactionProbe probe ? probe.probeTransaction() : null;
        return server != null && server.kind() == DBCServerTransaction.Kind.NONE;
    }

    /**
     * After a failed insert execution of a manual-commit load, before Retry or Skip: makes the load transaction hold
     * exactly the rows inserted before that execution. Skip assumed that a failed statement undoes only itself, but in
     * some databases an error ends the whole transaction (PostgreSQL aborts it and its COMMIT becomes a rollback,
     * SQL Server rolls it back on an error in a trigger or on a deadlock), and the rows inserted before were lost
     * without a word.
     * <ul>
     *     <li>Rolled back to the savepoint set before the execution: the transaction is usable again; the rows the
     *     execution inserted before it failed are undone and inserted again by the next try. Not when the database
     *     says it has no transaction any more ({@link DBCTransactionProbe}): the SQL Server driver skips the rollback to
     *     a savepoint without a transaction ({@code IF @@TRANCOUNT > 0}), so it would succeed after the server rolled
     *     everything back.</li>
     *     <li>No savepoint (the database has none) and not reported as an aborted transaction or a lost connection: the
     *     failed statement undid only itself.</li>
     *     <li>Otherwise the transaction is ended or can only be rolled back. When it held nothing but this execution's
     *     rows (they are still in the batch), it is rolled back (a lost connection cannot, but the server ended the
     *     transaction with it) and they are inserted again (Retry reconnects). When it held earlier rows or
     *     the emptying of the table, those are lost: the load stops and names them (the close tells the rollback).</li>
     * </ul>
     *
     * @throws DBCException when the database ended a transaction with earlier rows: the load stops
     */
    private void keepLoadTransaction(
        @NotNull DBCTransactionManager txnManager,
        @Nullable DBCSavepoint savepoint,
        @NotNull Throwable error
    ) throws DBCException {
        if (savepoint != null) {
            if (hasNoTransaction()) {
                log.debug("The load transaction ended with the failed insert");
            } else {
                try {
                    txnManager.rollback(targetSession, savepoint);
                    executeBatch.restoreAppliedRows();
                    return;
                } catch (Throwable e) {
                    log.debug("Can't roll back to the savepoint of the failed insert: " + e.getMessage());
                }
            }
        } else {
            DBPErrorAssistant.ErrorType errorType = DBExecUtils.discoverErrorType(targetSession.getDataSource(), error);
            if (errorType != DBPErrorAssistant.ErrorType.TRANSACTION_ABORTED && errorType != DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
                // The rows the execution inserted before the failure stay in the transaction
                executedUncommitted = true;
                return;
            }
        }
        if (truncateUncommitted || executedUncommitted) {
            insertStopped = true;
            throw stopException(NLS.bind(DTMessages.database_transfer_consumer_txn_ended,
                new Object[]{getTargetName(), rowsCommitted + 1, rowsExported, error.getMessage()}), error);
        }
        try {
            txnManager.rollback(targetSession, null);
        } catch (Throwable e) {
            // The connection is lost: the server ended the transaction with it, and Retry reconnects
            log.debug("Can't roll back the ended load transaction: " + e.getMessage());
        }
        executeBatch.restoreAppliedRows();
    }

    @Override
    public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
        boolean canceled = isTransferCanceled(session);
        try {
            if (!canceled && !insertStopped && bulkLoadManager == null) {
                if (rowsExported > 0) {
                    insertBatch(true);
                } else if (sourceRead && truncateUncommitted) {
                    commitLoad();
                }
            }
            if (!canceled && !insertStopped && sourceRead && bulkLoadManager != null) {
                // (commits the load)
                try {
                    bulkLoadManager.finishBulkLoad(targetSession);
                } catch (DBCException e) {
                    // The loader sends all rows at once and commits them: cut off, it may or may not have done it
                    stopWhenOutcomeUnknown(e, rowsCommitted + 1, rowsSkippedCommitted);
                    throw stopLoad(e.getMessage(), e);
                }
                if (numbers != null) {
                    numbers.committed();
                }
                resetUncommitted();
            } else if (executeBatch != null) {
                executeBatch.close();
                executeBatch = null;
            }
            emptied = !canceled && !insertStopped && sourceRead && truncated && rowsExported == 0;
        } finally {
            DBSDataManipulator targetObject = getTargetObject();
            if (!canceled && !isPreview && targetObject instanceof DBSDataManipulatorExt) {
                ((DBSDataManipulatorExt) targetObject).afterDataChange(
                    targetSession,
                    DBSManipulationType.INSERT,
                    targetAttributes.toArray(new DBSAttributeBase[0]),
                    new AbstractExecutionSource(getSourceObject(), targetContext, this));
            }
        }
    }

    private boolean isTransferCanceled(@NotNull DBCSession session) {
        return session.getProgressMonitor().isCanceled() ||
            (targetSession != null && targetSession.getProgressMonitor().isCanceled());
    }

    @Override
    public void close() {
        closeExporter();
    }

    private void initExporter(DBRProgressMonitor monitor) throws DBException {
        DBSObject targetDB = checkTargetContainer(monitor);

        DBPDataSourceContainer dataSourceContainer = targetDB.getDataSource().getContainer();
        if (!dataSourceContainer.hasModifyPermission(DBPDataSourcePermission.PERMISSION_IMPORT_DATA)) {
            throw new DBCException("Data transfer to database [" + dataSourceContainer.getName() + "] restricted by connection configuration");
        }

        try {
            useIsolatedConnection = isLoadInNewConnection(dataSourceContainer);
            targetContext = useIsolatedConnection ?
                DBUtils.getObjectOwnerInstance(targetDB).openIsolatedContext(monitor, "Data transfer consumer", null) : DBUtils.getDefaultContext(targetDB, false);
        } catch (DBException e) {
            throw new DBCException("Error opening new connection", e);
        }
        targetSession = targetContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Data load");
        targetSession.enableLogging(settings.isEnableQmLogging());
        targetZone = null;

        if (!isPreview) {
            if (!useIsolatedConnection) {
                endOpenTransaction(targetContext, targetSession);
            }
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(targetSession.getExecutionContext());
            if (txnManager != null && txnManager.isSupportsTransactions()) {
                oldAutoCommit = txnManager.isAutoCommit();
                if (settings.isUseTransactions() && canRollBackRows(monitor)) {
                    if (oldAutoCommit) {
                        txnManager.setAutoCommit(monitor, false);
                    }
                } else {
                    if (!oldAutoCommit) {
                        txnManager.setAutoCommit(monitor, true);
                    }
                }
            }
        }
    }

    /**
     * The rows of a table without transactions (MySQL MyISAM) stay whatever the load transaction does: rolled back to a savepoint
     * they would be inserted twice. Such a table is loaded as with "use transactions" off.
     */
    private boolean canRollBackRows(@NotNull DBRProgressMonitor monitor) {
        DBSDataManipulator targetObject = getTargetObject();
        try {
            return targetObject == null || targetObject.canRollBackRows(monitor);
        } catch (DBException e) {
            log.debug("Can't read whether '" + targetObject.getName() + "' has transactions", e);
            return true;
        }
    }

    /**
     * Whether the load runs in a connection of its own ("open new connections"; embedded drivers have only one).
     */
    private boolean isLoadInNewConnection(@NotNull DBPDataSourceContainer dataSourceContainer) {
        return !isPreview && settings.isOpenNewConnections() && !dataSourceContainer.getDriver().isEmbedded();
    }

    private static boolean hasOpenTransaction(@NotNull DBCExecutionContext context) {
        return QMUtils.isTransactionActive(context) || QMUtils.getTransactionState(context).isOpen();
    }

    /**
     * Without a new connection the load runs in a session of the connection itself, and its commits and its rollback on
     * a cancel would end a transaction the user left open there. That transaction is ended first by the user's answer:
     * Commit / Roll back / Cancel (the default; nothing is loaded). Also asked before the target DDL when it runs in that
     * session ({@link #createTargetDatabaseObjects}).
     */
    private void endOpenTransaction(@NotNull DBCExecutionContext context, @NotNull DBCSession session) throws DBException {
        if (!hasOpenTransaction(context)) {
            return;
        }
        String connection = context.getDataSource().getContainer().getName();
        String target = getTargetName();
        List<String> labels = List.of(DTMessages.sql_script_task_txn_commit, DTMessages.sql_script_task_txn_rollback,
            DTMessages.sql_script_task_txn_cancel);
        int choice = DBWorkbench.getPlatformUI().showUserChoice(DTMessages.sql_script_task_txn_title,
            NLS.bind(DTMessages.database_transfer_consumer_txn_before, connection, target), labels, List.of(), 2, 2).choiceIndex;
        if (choice != 0 && choice != 1) {
            throw new DBCException("Data load into " + target + " not started: the session of connection " + connection
                + " has a transaction that is not committed");
        }
        // Also a transaction begun with a statement in auto-commit mode, where the drivers refuse commit() and rollback()
        IdleTransactionMonitor.commitOrRollback(session, choice == 0);
    }

    @NotNull
    private String getTargetName() {
        DBSDataManipulator targetObject = getTargetObject();
        if (targetObject != null) {
            return DBUtils.getObjectFullName(targetObject, DBPEvaluationContext.UI);
        }
        // A table the transfer creates: not in the model yet
        DBSObjectContainer targetContainer = settings == null ? null : settings.getContainer();
        if (containerMapping != null && targetContainer != null) {
            return DBUtils.getObjectFullName(targetContainer, DBPEvaluationContext.UI) + "." + containerMapping.getTargetName(); //$NON-NLS-1$
        }
        return "?"; //$NON-NLS-1$
    }

    /**
     * What the load transaction holds that is not committed, as told to the user; null when nothing.
     */
    @Nullable
    private String describeUncommitted() {
        List<String> parts = new ArrayList<>();
        if (truncateUncommitted) {
            parts.add(DTMessages.database_transfer_consumer_rolled_back_truncate);
        }
        if (rowsExported > rowsCommitted) {
            parts.add(NLS.bind(DTMessages.database_transfer_consumer_rolled_back_rows,
                new Object[]{rowsExported - rowsCommitted, rowsCommitted + 1, rowsExported}));
        }
        return parts.isEmpty() ? null : String.join(", ", parts); //$NON-NLS-1$
    }

    private DBSObject checkTargetContainer(DBRProgressMonitor monitor) throws DBException {
        DBSDataManipulator targetObject = getTargetObject();
        if (targetObject == null) {
            DBSObjectContainer container = settings.getContainer();
            if (container instanceof DBPDataSourceContainer && container.getDataSource() == null) {
                // Init connection
                DBUtils.initDataSource(monitor, (DBPDataSourceContainer) settings.getContainer(), null);
            }
            if (settings.getContainer() == null) {
                throw new DBCException("Can't initialize database consumer. No target object and no target container");
            }
        }

        return targetObject == null ? settings.getContainer() : targetObject;
    }

    /**
     * Reads the counters that the numbers of the committed rows didn't move. In a connection shared with the user, the read
     * joins no transaction of theirs: it runs when the load's own has ended, and ends the one it begins itself before a
     * statement of another session can get into it.
     */
    private void readCounters(@NotNull DBCTransactionManager txnManager) {
        if (numbers == null || numbers.isEmpty()) {
            return;
        }
        try {
            boolean manualCommit = !txnManager.isAutoCommit();
            if (manualCommit) {
                holdInsert(txnManager);
                if (hasOpenTransaction(targetContext)) {
                    log.debug("The counters are not read: another statement began a transaction");
                    return;
                }
            }
            try {
                countersBehind = numbers.describeCountersBehind(targetSession);
            } finally {
                if (manualCommit) {
                    txnManager.rollback(targetSession, null);
                }
            }
        } catch (Exception e) {
            log.warn("Can't read the counters of " + getTargetName() + ": " + e.getMessage());
        } finally {
            numbers = null;
            endInsertHold();
        }
    }

    private void closeExporter() {
        if (!isPreview && targetSession != null && oldAutoCommit != null) {
            try {
                DBCTransactionManager txnManager = DBUtils.getTransactionManager(targetSession.getExecutionContext());
                if (txnManager != null && txnManager.isSupportsTransactions()) {
                    // Every uncommited data here is considered as fail, and we need to rollback them.
                    // The user is told what was undone (or that it could not be), never silently
                    if (!txnManager.isAutoCommit()) {
                        String uncommitted = describeUncommitted();
                        String connection = targetContext.getDataSource().getContainer().getName();
                        try {
                            txnManager.rollback(targetSession, null);
                        } catch (DBCException e) {
                            txnManager.restoreLostSessionMode(oldAutoCommit);
                            if (uncommitted != null) {
                                DBWorkbench.getPlatformUI().showError(DTMessages.database_transfer_consumer_rolled_back_title,
                                    NLS.bind(DTMessages.database_transfer_consumer_rollback_failed,
                                        new Object[]{getTargetName(), connection, uncommitted}), e);
                            }
                            throw e;
                        }
                        if (uncommitted != null) {
                            // A bulk load commits once, at its end
                            String message = bulkLoadManager != null && rowsCommitted == 0
                                ? DTMessages.database_transfer_consumer_rolled_back_all
                                : DTMessages.database_transfer_consumer_rolled_back;
                            resetUncommitted();
                            DBWorkbench.getPlatformUI().showWarningNotification(DTMessages.database_transfer_consumer_rolled_back_title,
                                NLS.bind(message, new Object[]{getTargetName(), connection, uncommitted}));
                        }
                    }
                    readCounters(txnManager);
                    txnManager.restoreAutoCommit(targetSession.getProgressMonitor(), oldAutoCommit);
                }
            } catch (Exception e) {
                log.debug("Error reverting auto-commit mode", e);
            }
        }

        try {
            if (targetSession != null) {
                targetSession.close();
                targetSession = null;
            }
        } catch (Throwable e) {
            log.debug(e);
        }
        if (targetContext != null && useIsolatedConnection) {
            DBUtils.closeSafely(targetContext);
            targetContext = null;
        }

        if (bulkLoadManager != null) {
            bulkLoadManager.close();
            bulkLoadManager = null;
        }
    }

    @Override
    public void initTransfer(
        @NotNull DBSObject sourceObject,
        @Nullable DatabaseConsumerSettings settings,
        @NotNull TransferParameters parameters,
        @Nullable IDataTransferProcessor processor,
        @Nullable Map<String, Object> processorProperties,
        @Nullable DBPProject project
    ) {
        this.settings = settings;
        if (settings != null) {
            this.containerMapping = settings.getDataMapping((DBSDataContainer) sourceObject);
        }
    }

    @Override
    public void startTransfer(DBRProgressMonitor monitor) throws DBException {
        // Create all necessary database objects
        monitor.beginTask("Create necessary database objects", 1);
        try {
            DBSObject dbObject = checkTargetContainer(monitor);

            if (!isPreview && containerMapping != null) {
                DBSObjectContainer container = settings.getContainer();
                if (container == null) {
                    throw new DBException("No target datasource - can't create target objects");
                }

                boolean hasNewObjects = createTargetDatabaseObjects(monitor, dbObject);

                if (hasNewObjects) {
                    DatabaseTransferUtils.refreshDatabaseModel(monitor, settings, containerMapping);
                }
            }
        } finally {
            monitor.done();
        }
    }

    /**
     * Refuses a table whose columns are all skipped, before any target is created, recreated or emptied. The INSERT would name
     * no column: a row of default values for each source row.
     */
    public void checkMappedColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isPreview || containerMapping == null || containerMapping.getMappingType() == DatabaseMappingType.skip) {
            return;
        }
        DBSObjectContainer container = settings.getContainer();
        if (container == null || container.getDataSource().getInfo().isDynamicMetadata()) {
            // A document database maps no columns
            return;
        }
        Collection<DatabaseMappingAttribute> attributes = containerMapping.getAttributeMappings(monitor);
        if (!attributes.isEmpty() && attributes.stream().allMatch(a -> a.getMappingType() == DatabaseMappingType.skip)) {
            throw new DBException(NLS.bind(DTMessages.database_transfer_consumer_no_columns,
                containerMapping.getSource().getName(), containerMapping.getTargetName()));
        }
        checkTargetColumns(monitor, container, attributes);
    }

    /**
     * Refuses a target column that the INSERT would write as another one, and two source columns that go into one target column:
     * a new column gets its name as typed, so {@code "v"} becomes {@code v}, and most servers take {@code a} and {@code A} for one
     * name. A recreated target was dropped before the server refused the new table.
     */
    private void checkTargetColumns(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer container,
        @NotNull Collection<DatabaseMappingAttribute> attributes
    ) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        SQLDialect dialect = dataSource.getSQLDialect();
        List<String> sources = new ArrayList<>();
        List<String> columns = new ArrayList<>();
        for (DatabaseMappingAttribute attribute : attributes) {
            String column;
            if (attribute.getMappingType() == DatabaseMappingType.existing && attribute.getTarget() != null) {
                DBStructUtils.checkWrittenNames(monitor, attribute.getTarget());
                column = attribute.getTarget().getName();
            } else if (attribute.getMappingType() == DatabaseMappingType.create) {
                String name = DatabaseTransferUtils.getTransformedName(dataSource, attribute.getTargetName(), false);
                column = dialect.isQuotedIdentifier(name)
                    ? dialect.getUnquotedIdentifier(name)
                    : dialect.storesUnquotedCase().transform(name);
            } else {
                continue;
            }
            sources.add(attribute.getSource() == null ? column : attribute.getSourceAttributeName(attribute.getSource()));
            columns.add(column);
        }
        int[] same = DBStructUtils.findSameColumnNames(monitor, container, columns);
        if (same != null) {
            String first = columns.get(same[0]);
            String second = columns.get(same[1]);
            throw new DBException(NLS.bind(
                first.equals(second) ? DTMessages.database_transfer_consumer_same_column : DTMessages.database_transfer_consumer_same_name,
                new Object[] {containerMapping.getSource().getName(), sources.get(same[0]), sources.get(same[1]), first,
                    containerMapping.getTargetName(), second}));
        }
    }

    /**
     * The target DDL runs in the metadata session and is committed there ({@link DatabaseTransferUtils#executeDDL}; MariaDB
     * and Oracle also commit DDL themselves). Where that session is the main session the query windows share (single
     * connection, embedded driver) and holds a transaction the user left open, the DDL must not end it: with new
     * connections the DDL runs in its own connection like the load, else the load's question is asked first (the load
     * runs in that session too).
     */
    private boolean createTargetDatabaseObjects(DBRProgressMonitor monitor, DBSObject dbObject) throws DBException {
        DBCExecutionContext metaContext = DBUtils.getDefaultContext(dbObject, true);
        DBCExecutionContext ddlContext = null;
        if (metaContext != null && metaContext == DBUtils.getDefaultContext(dbObject, false) && hasOpenTransaction(metaContext)) {
            if (isLoadInNewConnection(dbObject.getDataSource().getContainer())) {
                ddlContext = DBUtils.getObjectOwnerInstance(dbObject).openIsolatedContext(monitor, "Data transfer target metadata", null);
            } else {
                try (DBCSession session = metaContext.openSession(monitor, DBCExecutionPurpose.UTIL, "End active transaction")) {
                    endOpenTransaction(metaContext, session);
                }
            }
        }
        try (DBCSession session = ddlContext != null
            ? ddlContext.openSession(monitor, DBCExecutionPurpose.META, "Create target metadata")
            : DBUtils.openMetaSession(monitor, dbObject, "Create target metadata")) {
            // We may need to change active catalog to create target object in the proper location
            DBSCatalog oldCatalog = null;
            DBSSchema oldSchema = null;
            DBSCatalog catalog = dbObject instanceof DBSSchema ? DBUtils.getParentOfType(DBSCatalog.class, dbObject) : null;
            if (catalog != null) {
                var contextDefaults = session.getExecutionContext().getContextDefaults();
                if (contextDefaults != null && contextDefaults.supportsCatalogChange() && contextDefaults.getDefaultCatalog() != catalog) {
                    oldCatalog = contextDefaults.getDefaultCatalog();
                    oldSchema = contextDefaults.getDefaultSchema();
                    try {
                        contextDefaults.setDefaultCatalog(monitor, catalog, (DBSSchema) dbObject);
                    } catch (DBCException e) {
                        log.debug(e);
                    }
                }
            }
            try {
                return switch (containerMapping.getMappingType()) {
                    case create, recreate, existing -> createTargetTable(session, containerMapping);
                    default -> false;
                };
            } finally {
                if (oldCatalog != null) {
                    // Revert to old catalog
                    try {
                        session.getExecutionContext().getContextDefaults().setDefaultCatalog(monitor, oldCatalog, oldSchema);
                    } catch (DBCException e) {
                        log.debug(e);
                    }
                }
            }
        } finally {
            if (ddlContext != null) {
                DBUtils.closeSafely(ddlContext);
            }
        }
    }

    private boolean createTargetTable(DBCSession session, DatabaseMappingContainer containerMapping) throws DBException {
        DBSObjectContainer schema = settings.getContainer();
        if (schema == null) {
            throw new DBException("No target container selected");
        }
        if (session.getDataSource().getInfo().isDynamicMetadata()) {
            if (containerMapping.hasNewTargetObject()) {
                DBSDataManipulator target = DatabaseTransferUtils.createTargetDynamicTable(
                    session.getProgressMonitor(),
                    session.getExecutionContext(),
                    schema,
                    containerMapping,
                    containerMapping.getTarget() != null
                );
                if (target != null) {
                    DatabaseTransferUtils.setMappingTarget(containerMapping, target);
                    useDirectTarget = true;
                    return false;
                }
            }
            return true;
        } else {
            DBEPersistAction[] actions = DatabaseTransferUtils.generateTargetTableDDL(
                session.getProgressMonitor(),
                session.getExecutionContext(),
                schema,
                containerMapping,
                containerMapping.getChangedPropertiesMap(),
                settings);
            executeDDLWithScript(session, actions, "Can't create or update target table:");
            return actions.length > 0;
        }
    }

    /**
     * The table that {@link #startTransfer} created and that has no rows before the transfer of the data starts.
     */
    @Nullable
    public String getCreatedTableName() {
        return targetTableCreated ? containerMapping.getTargetFullName() : null;
    }

    private void executeDDLWithScript(
        @NotNull DBCSession session, @NotNull DBEPersistAction[] actions, @NotNull String messagePrefix) throws DBException {
        DatabaseTransferUtils.DDLResult result = DatabaseTransferUtils.executeDDL(session, actions);
        int applied = result.applied();
        DBException error = result.error();
        targetTableCreated = Arrays.stream(actions, 0, applied)
            .anyMatch(action -> CREATE_TABLE_PATTERN.matcher(CommonUtils.notEmpty(action.getScript())).lookingAt());
        if (applied < actions.length) {
            if (applied == 0) {
                if (error != null) {
                    throw new DBCException(messagePrefix + "\n" + SQLUtils.generateScript(session.getDataSource(), actions, false), error);
                }
                throw new DBInterruptedException("Canceled before the target table was created or updated");
            }
            // An unfinished target table stays in the database: a cancel or an error that does not say so would hide it
            String message = NLS.bind(
                error == null ? DTMessages.database_transfer_consumer_target_canceled : DTMessages.database_transfer_consumer_target_failed,
                SQLUtils.generateScript(session.getDataSource(), Arrays.copyOf(actions, applied), false).strip(),
                SQLUtils.generateScript(session.getDataSource(), Arrays.copyOfRange(actions, applied, actions.length), false).strip());
            throw error == null ? new DBCException(message) : new DBCException(message, error);
        }
    }

    @Override
    public void finishTransfer(@NotNull DBRProgressMonitor monitor, @Nullable Throwable error, @Nullable DBTTask task, boolean last) {
        boolean headlessMode = DBWorkbench.getPlatform().getApplication().isHeadlessMode();
        if (!last && duplicateRowsSkipped > 0) {
            log.info("Duplicate rows skipped in " + getTargetName() + ": " + duplicateRowsSkipped);
        }
        if (!last && statistics.getRowsLeftOut() > 0) {
            log.info("Rows not inserted into " + getTargetName() + " by the INSERT variant: "
                + (statistics.isRowsLeftOutPartial() ? "at least " : "") + statistics.getRowsLeftOut());
        }
        if (!last) {
            // Also after an error: the rows committed before it stay
            countersBehind.values().forEach(log::info);
        }
        if (last && error == null) {
            try {
                if (settings.hasPostTransferActions()
                    && settings.executePostTransferActions(monitor, checkTargetContainer(monitor))
                    && settings.getContainer() != null) {
                    DatabaseTransferUtils.refreshDatabaseModel(monitor, settings, containerMapping);
                }
            } catch (Exception e) {
                log.error("Error executing post-transfer actions", e);
                if (!headlessMode) {
                    DBWorkbench.getPlatformUI().showError(
                        "Post-transfer actions",
                        "Error executing post-transfer actions",
                        e);
                }
            }
            // Refresh navigator
            monitor.subTask("Refresh final database model");
            try {
                DBSObjectContainer container = settings.getContainer();
                DBNModel navigatorModel = DBNUtils.getNavigatorModel(container);
                if (navigatorModel != null) {
                    var node = DBNUtils.getNodeByObject(containerMapping.getTarget());
                    if (node == null) {
                        node = DBNUtils.getNodeByObject(container);
                    }
                    if (node != null) {
                        node.refreshNode(monitor, this);
                    }
                } else if (container instanceof DBPRefreshableObject refreshableObject) {
                    refreshableObject.refreshObject(monitor);
                }
            } catch (Exception e) {
                log.debug("Error refreshing database model after data consumer", e);
            }
        }

        if (!headlessMode && !last && settings.isOpenTableOnFinish() && error == null) {
            try {
                // Mappings can be outdated so is the target object.
                // This may happen when several database consumers point to the same container node
                if (!useDirectTarget) {
                    DatabaseTransferUtils.refreshDatabaseMappings(monitor, settings, containerMapping, true);
                }
            } catch (Exception e) {
                log.error("Error refreshing database model", e);
            }
            DBSDataManipulator targetObject = getTargetObject();
            if (targetObject != null) {
                // Refresh node first (this will refresh table data as well)
                try {
                    DBNModel navigatorModel = DBNUtils.getNavigatorModel(targetObject);
                    if (navigatorModel != null) {
                        DBNDatabaseNode objectNode = DBNUtils.getNodeByObject(targetObject);
                        if (objectNode != null) {
                            objectNode.refreshNode(monitor, DBNEvent.FORCE_REFRESH);
                        }
                    } else if (targetObject instanceof DBPRefreshableObject ro) {
                        ro.refreshObject(monitor);
                    }
                } catch (Exception e) {
                    log.error("Error refreshing object '" + targetObject.getName() + "'", e);
                }

                try {
                    DBWorkbench.getPlatformUI().openEntityEditor(targetObject);
                } catch (Exception e) {
                    log.error("Error opening entity editor for '" + targetObject.getName() + "'", e);
                }
            }
        }

        if (last && error == null) {
            final DataTransferRegistry registry = DataTransferRegistry.getInstance();
            for (Map.Entry<String, Map<String, Object>> entry : settings.getEventProcessors().entrySet()) {
                final DataTransferEventProcessorDescriptor descriptor = registry.getEventProcessorById(entry.getKey());
                if (descriptor == null) {
                    log.debug("Can't find event processor '" + entry.getKey() + "'");
                    continue;
                }
                try {
                    final IDataTransferEventProcessor<DatabaseTransferConsumer> processor = descriptor.create();

                    processor.processEvent(monitor, IDataTransferEventProcessor.Event.FINISH, this, task, entry.getValue());
                } catch (DBException e) {
                    DBWorkbench.getPlatformUI()
                        .showError(
                            "Transfer event processor",
                            "Error executing data transfer event processor '" + descriptor.getLabel() + "'",
                            e
                        );
                }
            }
        }
    }

    @Nullable
    public DBSDataContainer getSourceObject() {
        return containerMapping == null ? null : containerMapping.getSource();
    }

    @Nullable
    public DBSDataManipulator getTargetObject() {
        return containerMapping == null ? localTargetObject : containerMapping.getTarget();
    }

    public void setTargetObject(@Nullable DBSDataManipulator targetObject) {
        this.localTargetObject = targetObject;
    }

    public DBSObjectContainer getContainer() {
        return container;
    }

    @Override
    public String getObjectName() {
        if (targetObjectContainer != null) {
            return targetObjectContainer.getName();
        }

        DBSDataManipulator targetObject = getTargetObject();

        String targetName = null;
        if (targetObject != null) {
            targetName = DBUtils.getObjectFullName(targetObject, DBPEvaluationContext.UI);
        }

        if (targetName != null) {
            return targetName + " [Existing]";
        }

        if (containerMapping == null) {
            return "?";
        }

        targetName = containerMapping.getTargetFullName();

        // + " [No changes]";
        return switch (containerMapping.getMappingType()) {
            case create -> targetName + " [Create]";
            case recreate -> targetName + " [Recreate]";
            case existing -> {
                for (DatabaseMappingAttribute attr : containerMapping.getAttributeMappings(new VoidProgressMonitor())) {
                    if (attr.getMappingType() == DatabaseMappingType.create) {
                        yield targetName + " [Alter]";
                    }
                }
                yield targetName;
            }
            case skip -> "[Skip]";
            default -> targetName + " [Existing]";
        };
    }

    @Override
    public DBPImage getObjectIcon() {
        if (targetObjectContainer != null) {
            return DBIcon.TREE_FOLDER_TABLE;
        }
        DBSDataManipulator targetObject = getTargetObject();
        if (targetObject instanceof DBPImageProvider) {
            return DBValueFormatting.getObjectImage(targetObject);
        }
        return DBIcon.TREE_TABLE;
    }

    @Override
    public String getObjectContainerName() {
        if (targetObjectContainer != null) {
            return DBUtils.getObjectFullName(targetObjectContainer, DBPEvaluationContext.UI);
        }
        DBPDataSourceContainer container = getDataSourceContainer();
        return container != null ? container.getName() : "?";
    }

    @Override
    public DBPImage getObjectContainerIcon() {
        if (targetObjectContainer != null) {
            return DBIcon.TREE_FOLDER_TABLE;
        }
        DBPDataSourceContainer container = getDataSourceContainer();
        return container != null ? container.getDriver().getIcon() : null;
    }

    @Override
    public boolean isConfigurationComplete() {
        if (localTargetObject != null) {
            return true;
        }
        return containerMapping != null &&
            (containerMapping.getTarget() != null || !CommonUtils.isEmpty(containerMapping.getTargetName()));
    }

    @Override
    public DBPDataSourceContainer getDataSourceContainer() {
        if (targetObjectContainer != null) {
            return targetObjectContainer.getDataSource().getContainer();
        }
        DBSDataManipulator targetObject = getTargetObject();
        if (targetObject != null) {
            return targetObject.getDataSource().getContainer();
        }
        DBSObjectContainer container = settings.getContainer();
        if (container != null) {
            return container.getDataSource().getContainer();
        }
        return null;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DatabaseTransferConsumer &&
            CommonUtils.equalObjects(getTargetObject(), ((DatabaseTransferConsumer) obj).getTargetObject());
    }

    @Override
    public boolean supportsChangingReferentialIntegrity(@NotNull DBRProgressMonitor monitor) throws DBException {
        return checkTargetContainer(monitor) instanceof DBPReferentialIntegrityController;
    }

    @Override
    public void enableReferentialIntegrity(@NotNull DBRProgressMonitor monitor, boolean enable) throws DBException {
        DBSObject dbsObject = checkTargetContainer(monitor);
        if (!(dbsObject instanceof DBPReferentialIntegrityController controller)) {
            throw new DBException("Changing referential integrity is unsupported!");
        }
        controller.enableReferentialIntegrity(monitor, enable);
    }

    @Nullable
    @Override
    public String getChangeReferentialIntegrityStatement(@NotNull DBRProgressMonitor monitor, boolean enable) throws DBException {
        DBSObject dbsObject = checkTargetContainer(monitor);
        if (dbsObject instanceof DBPReferentialIntegrityController) {
            return ((DBPReferentialIntegrityController) dbsObject).getChangeReferentialIntegrityStatement(monitor, enable);
        }
        return null;
    }

    public DatabaseConsumerSettings getSettings() {
        return settings;
    }

    @Override
    @NotNull
    public DBCStatistics getStatistics() {
        return statistics;
    }

    /**
     * The rows that did not reach the tables without anyone being asked about them: left out by "Ignore duplicate rows" because of a
     * unique key, or by the INSERT variant of the destination.
     *
     * @return null when there are none, or nothing is known of them
     */
    @Nullable
    public static String describeRowsLeftOut(@NotNull List<DataTransferPipe> pipes) {
        long duplicates = 0;
        DBCStatistics total = new DBCStatistics();
        for (DataTransferPipe pipe : pipes) {
            if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer) {
                duplicates += consumer.duplicateRowsSkipped;
                total.accumulate(consumer.statistics);
            }
        }
        List<String> texts = new ArrayList<>();
        if (duplicates > 0) {
            texts.add(NLS.bind(DTMessages.database_transfer_consumer_duplicates_skipped, duplicates));
        }
        if (total.getRowsLeftOut() > 0) {
            texts.add(NLS.bind(total.isRowsLeftOutPartial() ? DTMessages.database_transfer_consumer_left_out_partial
                : DTMessages.database_transfer_consumer_left_out, total.getRowsLeftOut()));
        }
        return texts.isEmpty() ? null : String.join(", ", texts);
    }

    /**
     * The tables that a transfer emptied and wrote no rows to, because its source has none.
     *
     * @return null when there are none
     */
    @Nullable
    public static String describeEmptied(@NotNull List<DataTransferPipe> pipes) {
        Set<String> tables = new LinkedHashSet<>();
        for (DataTransferPipe pipe : pipes) {
            if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer && consumer.emptied) {
                tables.add(consumer.getTargetName());
            }
        }
        return tables.isEmpty() ? null : NLS.bind(DTMessages.database_transfer_consumer_emptied, String.join(", ", tables));
    }

    /**
     * The source columns that a saved task left out because its mapping doesn't have them, with the names of their tables.
     *
     * @return null when there are none
     */
    @Nullable
    public static String describeColumnsNotMapped(@NotNull List<DataTransferPipe> pipes) {
        Set<String> columns = new LinkedHashSet<>();
        for (DataTransferPipe pipe : pipes) {
            if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer && consumer.containerMapping != null) {
                columns.addAll(consumer.containerMapping.getColumnsNotMapped());
            }
        }
        return columns.isEmpty() ? null : NLS.bind(DTMessages.database_transfer_consumer_columns_not_mapped, String.join(", ", columns));
    }

    /**
     * The columns whose counter gives numbers that are written already, each with the statement that moves the counter.
     */
    @NotNull
    public static Collection<String> describeCountersBehind(@NotNull List<DataTransferPipe> pipes) {
        Map<String, String> lines = new LinkedHashMap<>();
        for (DataTransferPipe pipe : pipes) {
            if (pipe.getConsumer() instanceof DatabaseTransferConsumer consumer) {
                // The last of several loads into a table read its counter last
                lines.putAll(consumer.countersBehind);
            }
        }
        return lines.values();
    }

    /**
     * Takes the columns of the read and no rows.
     */
    private static class SourceColumnCheck extends DatabaseTransferConsumer {
        private final DatabaseTransferConsumer target;

        SourceColumnCheck(@NotNull DatabaseTransferConsumer target) {
            this.target = target;
        }

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBCException {
            target.rsAttributes = DTUtils.makeLeafAttributeBindings(session, target.containerMapping.getSource(), resultSet);
            target.checkMappedColumns();
        }

        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void close() {
        }
    }

    private class PreviewBatch implements DBSDataManipulator.ExecuteBatch {
        @NotNull
        @Override
        public DBSDataManipulator.ExecuteBatch add(@NotNull Object[] attributeValues) {
            previewRows.add(attributeValues);
            return this;
        }

        @NotNull
        @Override
        public DBCStatistics execute(@NotNull DBCSession session, @NotNull Map<String, Object> options) throws DBCException {
            return new DBCStatistics();
        }

        @Override
        public void generatePersistActions(@NotNull DBCSession session, @NotNull List<DBEPersistAction> actions, @NotNull Map<String, Object> options) throws DBCException {

        }

        @Override
        public void close() {

        }
    }

    /*
     * This class is only suitable for data transfer preview.
     */
    private static class PreviewColumnInfo extends AbstractAttribute implements DBSEntityAttribute {
        private final DBSEntity entity;
        private final DBDAttributeBinding binding;

        public PreviewColumnInfo(DBSEntity entity, DBDAttributeBinding binding, int index) {
            super(binding.getName(), binding.getTypeName(), -1, index, binding.getMaxLength(), null, null, false, false);
            this.entity = entity;
            this.binding = binding;
        }

        @Nullable
        @Override
        public String getDefaultValue() {
            return null;
        }

        @NotNull
        @Override
        public DBSEntity getParentObject() {
            return entity;
        }

        @NotNull
        @Override
        public DBPDataSource getDataSource() {
            return this.binding.getDataSource();
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return this.binding.getDataKind();
        }
    }

    public void setSettings(@Nullable DatabaseConsumerSettings settings) {
        this.settings = settings;
    }

    public void setContainerMapping(@Nullable DatabaseMappingContainer containerMapping) {
        this.containerMapping = containerMapping;
    }

    @Override
    public String toString() {
        return containerMapping.getTargetFullName();
    }
}
