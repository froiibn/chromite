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
package com.seizia.chromite.model.admin.dashboard;

import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.JexlExpression;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.dashboard.DBDashboardCalcType;
import com.seizia.chromite.model.dashboard.DBDashboardFetchType;
import com.seizia.chromite.model.dashboard.DBDashboardMapQuery;
import com.seizia.chromite.model.dashboard.DBDashboardValueType;
import com.seizia.chromite.model.dashboard.DashboardConstants;
import com.seizia.chromite.model.dashboard.registry.DashboardItemConfiguration;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.SessionStatementGuard;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 서버 대시보드 차트의 값을 읽는다(연결 하나, 차트 여러 개).
 *
 * 설계: SWT에서는 이 일을 UI 플러그인 {@code com.seizia.chromite.ui.dashboard}가 한다. 질의 실행과 결과 모양 바꾸기는
 * {@code DashboardUpdater}(updateDashboard, readMapQueryData, fetchDashboardMapData, fetchDashboardData, transposeDataset), 차분 계산은
 * 차트 그리기 클래스 {@code DashboardRendererTimeseries#updateDashboardData}에 있고, 둘 다 SWT·JFreeChart 화면 객체에 묶여 있다.
 * Swing 번들은 SWT 플러그인을 쓸 수 없으므로 화면과 상관없는 부분만 이 모델 클래스로 다시 만들었다. 정의(질의, 계산 방식, 값 형식)는
 * DBeaver 모델({@link DashboardItemConfiguration})을 그대로 읽는다.
 * <ul>
 *     <li>한 번 읽을 때 같은 맵 질의(예: MySQL {@code SHOW GLOBAL STATUS})는 한 번만 실행하고 그 값을 쓰는 차트가 나눠 쓴다(SWT와 같음).</li>
 *     <li>차트 하나의 질의가 실패해도 다른 차트는 계속 읽는다. SWT는 그 차트의 자동 갱신을 끄지만, 여기서는 오류를 결과로 돌려주고
 *     끌지 말지는 화면이 정한다. 사용자의 세션에서 읽는 연결("단일 연결")의 PostgreSQL에서는 실패한 질의가 트랜잭션 전체를 못 쓰게 만들므로
 *     질의마다 저장점으로 되돌린다({@link SessionStatementGuard}, 읽기라 성공해도 남길 것이 없다).</li>
 *     <li>차분({@code calc="delta"})은 직전 값과의 차이를 두 읽기 사이의 시간(밀리초)으로 나눈 초당 값이다. SWT는 초 단위로 버린 경과 시간으로
 *     나누어 1.9초 간격이 1초로 계산되는 일이 있었다. 반올림 규칙(값 형식이 {@code decimal}이 아니면 정수로)은 SWT와 같다.</li>
 *     <li>읽은 시각은 결과의 {@code STAT_TIMESTAMP} 열이 있으면 그 값, 없으면 읽은 때다(SWT와 같음). 날짜 말고 숫자(1970-01-01 UTC부터의
 *     밀리초)도 받는다. 서버가 통계를 몇 초마다 모아 그 시각을 초 수로 주는 경우(Altibase 계열 {@code V$SYSSTAT}의 {@code base time in second})
 *     그 시각으로 나누어야 초당 값이 고르다. 날짜로 바꾸면 서버의 시간대 없는 시각이 클라이언트 시간대로 읽혀 시간 축이 어긋난다.
 *     시각이 그대로면(서버가 아직 다시 모으지 않음) 차분 점을 만들지 않는다.</li>
 *     <li>차트 질의는 사용자가 쓴 글일 수 있다(작업 공간 설정의 {@code dashboards.xml}에 있는 사용자 정의 차트). 그래서 읽기 전용 연결이면
 *     차트 질의를 보내기 전에 쿼리 창과 같은 판단({@link SQLReadOnlyCheck#getRefusal})을 거치고, 데이터나 개체를 바꾸거나 세션을
 *     읽기·쓰기로 바꾸는 질의는 그 차트의 오류로 거절한다({@link #checkReadOnly}). SQL Server는 연결의 읽기 전용 설정을 무시하고 Oracle은 막지 않아, 전에는 새로 고칠 때마다 실행·커밋됐다.
 *     맵 질의({@link DBDashboardMapQuery})는 플러그인 정의에만 있어 사용자가 쓸 수 없으므로 판단하지 않는다.</li>
 * </ul>
 * 같은 작업 안에서만 부른다(직전 값을 들고 있어 여러 스레드에서 동시에 부르지 않는다).
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/swing-dashboard.md)
 * - 2026-11-17 숫자 {@code STAT_TIMESTAMP}(UTC 밀리초)를 받음: Altibase 계열 개요 차트 (docs/chromite/swing-admin-tools.md "Altibase 계열 개요")
 * - 2026-12-11 읽기 전용 연결에서 데이터나 개체를 바꾸는 차트 질의를 보내지 않고 그 차트의 오류로 거절(앱 변경 277,
 *   docs/chromite/swing-sql-exec-safety.md "사용자가 쓴 SQL을 보내는 다른 길")
 * - 2026-12-12 세션을 읽기·쓰기로 바꾸는 차트 질의도 그 거절 글로 거절({@link SQLReadOnlyCheck#getRefusal}). 차트가 그 질의를 새로 고칠
 *   때마다 보내 차트 세션이 읽기·쓰기가 되고 다음 질의의 프로시저 호출이 썼다(앱 변경 326, docs/chromite/swing-sql-exec-safety.md
 *   "읽기·쓰기 전환을 모든 경로에서 거절")
 * - 2026-12-26 연결 유형의 쓰기 허용 시간 밖이면 쓰는 차트 질의도 그 차트의 오류로 거절. 시간은 바뀌므로 기억하지 않고 새로 고칠 때마다 판단 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-27 차트 질의에서 CR로 끝낸 줄 주석이 뒤의 글을 삼키지 않게 함 (작업 860,
 *   docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 * - 2026-12-27 트랜잭션 안에서 읽을 때 실패한 차트가 나머지 차트를 막지 않음 (작업 924, docs/chromite/swing-admin-tools.md
 *   "단일 연결의 읽기")
 */
public final class DashboardSampler {

    private static final Log log = Log.getLog(DashboardSampler.class);

    private record RawPoint(long time, @NotNull Map<String, Double> values) {
    }

    /**
     * Last raw values of the delta charts, by chart id.
     */
    private final Map<String, RawPoint> lastRaw = new HashMap<>();

    /**
     * The read-only refusal of a chart query text, empty when it is sent ({@link #checkReadOnly}), by text.
     */
    private final Map<String, Optional<String>> refusals = new HashMap<>();

    /**
     * Reads the current values of the charts.
     *
     * @return the sample of each chart, in the order of the charts
     */
    @NotNull
    public Map<DashboardItemConfiguration, DashboardSample> sample(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCSession session,
        @NotNull Collection<DashboardItemConfiguration> items
    ) {
        session.enableLogging(false);
        // Each map query runs once per read; its result (or error) serves all charts over it
        Map<DBDashboardMapQuery, MapResult> mapResults = new HashMap<>();
        Map<DBDashboardMapQuery, DBException> mapErrors = new HashMap<>();
        Map<DashboardItemConfiguration, DashboardSample> result = new LinkedHashMap<>();
        for (DashboardItemConfiguration item : items) {
            if (monitor.isCanceled()) {
                break;
            }
            DashboardSample sample;
            try {
                List<RawPoint> rows;
                DBDashboardMapQuery mapQuery = item.getMapQuery();
                if (mapQuery != null) {
                    DBException mapError = mapErrors.get(mapQuery);
                    if (mapError != null) {
                        throw mapError;
                    }
                    MapResult map = mapResults.get(mapQuery);
                    if (map == null) {
                        try (SessionStatementGuard guard = SessionStatementGuard.begin(session)) {
                            map = readMapQuery(monitor, session, mapQuery);
                        } catch (DBException e) {
                            mapErrors.put(mapQuery, e);
                            throw e;
                        }
                        mapResults.put(mapQuery, map);
                    }
                    rows = readMapItem(item, map);
                } else {
                    try (SessionStatementGuard guard = SessionStatementGuard.begin(session)) {
                        rows = readQueries(monitor, session, item);
                    }
                }
                sample = calculate(item, rows);
            } catch (Throwable e) {
                log.debug("Error reading dashboard '" + item.getId() + "'", e);
                lastRaw.remove(item.getId());
                sample = DashboardSample.failed(e);
            }
            result.put(item, sample);
        }
        return result;
    }

    /**
     * Forgets the last values of the delta charts (the next read only sets the base again).
     */
    public void reset() {
        lastRaw.clear();
    }

    private record MapResult(long time, @NotNull Map<String, Object> values) {
    }

    @NotNull
    private static MapResult readMapQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCSession session,
        @NotNull DBDashboardMapQuery mapQuery
    ) throws DBException {
        Map<String, Object> values = new HashMap<>();
        long time = System.currentTimeMillis();
        String queryText = SQLScriptParser.fixLineFeeds(session.getDataSource(), mapQuery.getQueryText());
        try (DBCStatement dbStat = session.prepareStatement(DBCStatementType.QUERY, queryText, false, false, false)) {
            if (dbStat.executeStatement()) {
                try (DBCResultSet dbResults = dbStat.openResultSet()) {
                    time = System.currentTimeMillis();
                    while (dbResults != null && dbResults.nextRow()) {
                        values.put(CommonUtils.toString(dbResults.getAttributeValue(0)), dbResults.getAttributeValue(1));
                    }
                }
            }
        } catch (DBException e) {
            throw e;
        } catch (Exception e) {
            throw new DBCException("Error reading map query '" + mapQuery.getId() + "' data", e);
        }
        return new MapResult(time, values);
    }

    /**
     * Values of a chart over a map query: the listed keys, or the formula over all values (SWT {@code fetchDashboardMapData}).
     */
    @NotNull
    private static List<RawPoint> readMapItem(@NotNull DashboardItemConfiguration item, @NotNull MapResult map) throws DBException {
        String[] mapKeys = item.getMapKeys();
        String[] mapLabels = item.getMapLabels();
        Map<String, Double> values = new LinkedHashMap<>();
        if (!ArrayUtils.isEmpty(mapKeys)) {
            if (ArrayUtils.isEmpty(mapLabels) || mapLabels.length < mapKeys.length) {
                mapLabels = mapKeys;
            }
            for (int i = 0; i < mapKeys.length; i++) {
                Double value = toDouble(map.values().get(mapKeys[i]));
                if (value != null) {
                    values.put(mapLabels[i], value);
                }
            }
        } else {
            JexlExpression formula = item.getMapFormulaExpr();
            if (formula == null) {
                return List.of();
            }
            Map<String, Object> ciMap = new HashMap<>(map.values().size());
            for (Map.Entry<String, Object> entry : map.values().entrySet()) {
                // SHOW GLOBAL STATUS returns text: give the formula numbers
                Object value = entry.getValue();
                Double number = toDouble(value);
                ciMap.put(entry.getKey().toLowerCase(Locale.ENGLISH), number != null ? (Object) number : value);
            }
            Object result;
            try {
                result = formula.evaluate(new MapContext(ciMap, item));
            } catch (Exception e) {
                if (CommonUtils.getRootCause(e) instanceof ArithmeticException) {
                    // Division by zero (e.g. no key reads yet): the value is undefined at this moment, not an error
                    return List.of();
                }
                // Shown on the chart: the JEXL message names internal classes, so it goes only to the log
                log.debug("Error evaluating the formula of dashboard '" + item.getId() + "'", e);
                throw new DBException("The formula of the chart cannot be evaluated: " + formula.getSourceText());
            }
            if (!(result instanceof Number number)) {
                return List.of();
            }
            String name = !ArrayUtils.isEmpty(mapLabels) ? mapLabels[0] : item.getName();
            values.put(name, number.doubleValue());
        }
        return List.of(new RawPoint(map.time(), values));
    }

    /**
     * Variables of a map formula: {@code map} (values by lower case key) and {@code dashboard}, as in SWT.
     */
    private record MapContext(@NotNull Map<String, Object> map, @NotNull DashboardItemConfiguration dashboard) implements JexlContext {
        @Override
        public Object get(String name) {
            return switch (name) {
                case "map" -> map; //$NON-NLS-1$
                case "dashboard" -> dashboard; //$NON-NLS-1$
                default -> null;
            };
        }

        @Override
        public void set(String name, Object value) {
            log.debug("Dashboard formulas cannot set variables");
        }

        @Override
        public boolean has(String name) {
            return "map".equals(name) || "dashboard".equals(name); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Runs the queries of a chart (SWT {@code updateDashboard} and {@code fetchDashboardData}).
     */
    @NotNull
    private List<RawPoint> readQueries(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCSession session,
        @NotNull DashboardItemConfiguration item
    ) throws DBException {
        List<RawPoint> rows = new ArrayList<>();
        for (DashboardItemConfiguration.QueryMapping query : item.getQueries()) {
            if (monitor.isCanceled()) {
                break;
            }
            String queryText = SQLScriptParser.fixLineFeeds(session.getDataSource(), query.getQueryText());
            checkReadOnly(session.getDataSource(), queryText);
            try (DBCStatement dbStat = session.prepareStatement(DBCStatementType.QUERY, queryText, false, false, false)) {
                if (dbStat.executeStatement()) {
                    try (DBCResultSet dbResults = dbStat.openResultSet()) {
                        if (dbResults != null) {
                            rows.addAll(readResults(item, dbResults));
                        }
                    }
                }
            } catch (DBException e) {
                throw e;
            } catch (Exception e) {
                throw new DBCException("Error reading dashboard '" + item.getId() + "'", e);
            }
        }
        return rows;
    }

    /**
     * On a connection that refuses writes now ({@link SQLReadOnlyCheck#isRefusing}), refuses a chart query that changes data
     * or objects or switches the session to read-write ({@link SQLReadOnlyCheck#getRefusal}) before it is sent: the refusal
     * becomes the chart's error. The read-only verdict of a text is kept, as the same queries are read again at every
     * refresh; the one of the write hours ends with them.
     */
    private void checkReadOnly(@NotNull DBPDataSource dataSource, @NotNull String queryText) throws DBCException {
        if (!SQLReadOnlyCheck.isRefusing(dataSource.getContainer())) {
            return;
        }
        // The text is split as a script: one chart query may hold several statements
        Function<String, Optional<String>> judge = text -> Optional.ofNullable(SQLReadOnlyCheck.getRefusal(
            dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource), SQLScriptParser.parseScript(dataSource, text)));
        Optional<String> refusal = dataSource.getContainer().isConnectionReadOnly()
            ? refusals.computeIfAbsent(queryText, judge) : judge.apply(queryText);
        if (refusal.isPresent()) {
            throw new DBCException(refusal.get());
        }
    }

    @NotNull
    private static List<RawPoint> readResults(@NotNull DashboardItemConfiguration item, @NotNull DBCResultSet dbResults) throws DBCException {
        List<String> columns = new ArrayList<>();
        int timestampColumn = -1;
        List<? extends DBCAttributeMetaData> attributes = dbResults.getMeta().getAttributes();
        for (int i = 0; i < attributes.size(); i++) {
            DBCAttributeMetaData attribute = attributes.get(i);
            String name = attribute.getLabel();
            if (CommonUtils.isEmpty(name)) {
                name = attribute.getName();
            }
            if (DashboardConstants.RS_COL_TIMESTAMP.equalsIgnoreCase(name)) {
                timestampColumn = i;
            }
            columns.add(name);
        }
        boolean byRows = item.getFetchType() == DBDashboardFetchType.rows;
        long now = System.currentTimeMillis();
        List<RawPoint> rows = new ArrayList<>();
        Map<String, Double> transposed = new LinkedHashMap<>();
        int rowIndex = 0;
        while (dbResults.nextRow() && rowIndex < item.getMaxItems()) {
            rowIndex++;
            long time = now;
            if (timestampColumn >= 0) {
                Object stamp = dbResults.getAttributeValue(timestampColumn);
                if (stamp instanceof Date date) {
                    time = date.getTime();
                } else if (stamp instanceof Number millis) {
                    // Milliseconds since 1970-01-01 UTC: an instant, not a wall clock time read in the client's time zone
                    time = millis.longValue();
                }
            }
            if (byRows) {
                // First column is the series name, the second its value (SWT transposeDataset with one value column)
                if (columns.size() >= 2) {
                    String name = CommonUtils.toString(dbResults.getAttributeValue(0), String.valueOf(rowIndex));
                    Double value = toDouble(dbResults.getAttributeValue(1));
                    if (value != null) {
                        transposed.put(name, value);
                    }
                }
                continue;
            }
            Map<String, Double> values = new LinkedHashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                if (i == timestampColumn) {
                    continue;
                }
                Double value = toDouble(dbResults.getAttributeValue(i));
                if (value != null) {
                    values.put(columns.get(i), value);
                }
            }
            rows.add(new RawPoint(time, values));
        }
        if (byRows) {
            rows.add(new RawPoint(now, transposed));
        }
        return rows;
    }

    /**
     * Turns read values into chart points: as they are, or the change per second since the last read.
     */
    @NotNull
    private DashboardSample calculate(@NotNull DashboardItemConfiguration item, @NotNull List<RawPoint> rows) {
        boolean replace = item.getFetchType() == DBDashboardFetchType.stats;
        List<DashboardSample.Point> points = new ArrayList<>();
        if (item.getCalcType() == DBDashboardCalcType.delta) {
            RawPoint previous = lastRaw.get(item.getId());
            for (RawPoint row : rows) {
                if (previous != null && row.time() > previous.time()) {
                    double seconds = (row.time() - previous.time()) / 1000.0;
                    Map<String, Double> values = new LinkedHashMap<>();
                    for (Map.Entry<String, Double> entry : row.values().entrySet()) {
                        Double before = previous.values().get(entry.getKey());
                        if (before == null) {
                            continue;
                        }
                        double delta = (entry.getValue() - before) / seconds;
                        if (item.getValueType() != DBDashboardValueType.decimal) {
                            delta = Math.round(delta);
                        }
                        // A counter that went back (server restart, statistics reset) has no rate for this interval
                        if (delta >= 0) {
                            values.put(entry.getKey(), delta);
                        }
                    }
                    points.add(new DashboardSample.Point(row.time(), values));
                }
                previous = row;
            }
            if (previous != null) {
                lastRaw.put(item.getId(), previous);
            }
        } else {
            for (RawPoint row : rows) {
                points.add(new DashboardSample.Point(row.time(), row.values()));
            }
        }
        return new DashboardSample(points, replace, null);
    }

    @Nullable
    private static Double toDouble(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
