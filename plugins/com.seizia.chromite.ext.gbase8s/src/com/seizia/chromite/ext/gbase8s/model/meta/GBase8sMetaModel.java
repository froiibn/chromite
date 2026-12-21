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

package com.seizia.chromite.ext.gbase8s.model.meta;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.gbase8s.GBase8sConstants;
import com.seizia.chromite.ext.gbase8s.GBase8sUtils;
import com.seizia.chromite.ext.gbase8s.model.*;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCBasicDataTypeCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.*;

/**
 * @author Chao Tian
 *
 * 설계: GBase 8s는 한 데이터베이스에 같은 이름의 루틴을 인수 형식으로 갈라 둘 수 있다. 특정 이름은 루틴을 만들 때 준 것만 있다. 그래서
 * 겹쳐 쓴 이름을 알리고({@link #supportsOverloadedProcedureNames}) DROP은 서버가 그 루틴에 둔 인수 형식으로 루틴 하나를 가리킨다
 * ({@code sysprocedures.paramtypes}, {@link #getProcedureSignature}).
 * 루틴 목록은 {@code sysprocedures}의 행마다 루틴 하나를 두고 그 {@code procid}를 함께 둔다({@link GBase8sProcedure#getProcId}). 원본
 * ({@link #getProcedureDDL})과 DROP은 그 procid의 행을 읽는다. 같은 이름의 루틴은 특정 이름이 없으면 procid로만 가를 수 있다. 목록에서
 * 읽지 않은 루틴(procid 없음)은 같은 이름의 행 가운데 특정 이름으로 고르고, 특정 이름이 없으면 행이 하나일 때만 쓴다.
 * 원본과 DROP이 읽는 행은 스키마가 소유자일 때만 소유자로 거른다. 드라이버 기본값인 Oracle 모드({@code SQLMODE=oracle})에서 이 모델의
 * 스키마는 루틴의 소유자가 아니라 데이터베이스다(테이블 읽기의 {@code 스키마.systables}, 시스템 스키마 {@code sysmaster} 등). 다른 모드에서는
 * 거른다: ANSI 데이터베이스에서는 소유자가 서명의 일부라, 다른 소유자의 루틴을 이 스키마 이름의 DROP 글로 쓰면 다른 루틴을 가리킬 수 있다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴을 서버의 인수 형식으로 지움. 겹쳐 쓴 루틴 하나를 지우는 글이 이름뿐이라 서버가 거절했다 (결함 657,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 * - 2026-12-21 Chromite: 루틴 목록이 같은 이름의 루틴을 하나로 합치지 않고 procid를 둠. 원본과 DROP이 그 procid로 루틴의 행을 읽음.
 *   겹쳐 쓴 루틴은 목록에 첫 하나만 보이고 원본은 같은 이름의 모든 루틴을 이어 붙였다 (결함 661, docs/chromite/model-fixes.md
 *   "다른 서버의 일반 모델 루틴 읽기")
 * - 2026-12-21 Chromite: Oracle 모드에서 원본과 DROP이 읽는 {@code sysprocedures} 행에 소유자 조건({@code owner=스키마})을 두지 않음. 그
 *   모드에서 스키마는 데이터베이스 이름이라 목록의 루틴을 지우는 글이 "no longer exists"로 멈췄다. 목록에서 쓰이지 않던 {@code funcMap}을 지움 (결함 666,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 * - 2026-12-21 Chromite: 루틴 목록의 문장과 결과 집합을 try-with-resources로 닫음. 전에는 어느 길에서도 닫지 않아 메타 연결에 남았다
 *   (결함 672, docs/chromite/model-fixes.md "GBase 8s 루틴 목록의 닫지 않은 문장")
 */
public class GBase8sMetaModel extends GenericMetaModel {

    private static final Log log = Log.getLog(GBase8sMetaModel.class);

    // TABLE_TYPE: String {@code =>} table type. ('TABLE', 'VIEW', 'SYSTEM TABLE')
    private static final String[] VALID_TABLE_TYPES = { "T", "V" };
    // TABLE_TYPE: String {@code =>} table type. ('SYNONYM')
    private static final String[] VALID_SYNONYM_TYPES = { "S" };
    private Boolean readDefaultStrAvailable;

    public GBase8sMetaModel() {
        super();
    }

    @Override
    public JDBCBasicDataTypeCache<GenericStructContainer, ? extends JDBCDataType> createDataTypeCache(
            @NotNull GenericStructContainer container) {
        return new GBase8sDataTypeCache(container);
    }

    /**
     * Catalog
     */
    @Override
    public GenericCatalog createCatalogImpl(@NotNull GenericDataSource dataSource, @NotNull String catalogName) {
        return new GBase8sCatalog(dataSource, catalogName);
    }

    /**
     * Procedure
     */
    @NotNull
    public GenericProcedure createProcedureImpl(
        @NotNull GenericStructContainer container,
        @NotNull String procedureName,
        String specificName,
        String remarks,
        @NotNull DBSProcedureType procedureType,
        GenericFunctionResultType functionResultType
    ) {
        return new GBase8sProcedure(container, procedureName, specificName, remarks, procedureType, functionResultType);
    }

    /**
     * Schema
     */
    @Override
    public GenericSchema createSchemaImpl(@NotNull GenericDataSource dataSource, @Nullable GenericCatalog catalog,
            @NotNull String schemaName) throws DBException {
        return new GBase8sSchema(dataSource, catalog, schemaName);
    }

    /**
     * Synonym
     */
    @Override
    public GenericSynonym createSynonymImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container,
            @NotNull JDBCResultSet dbResult) throws DBException {
        String name = JDBCUtils.safeGetString(dbResult, "TABLE_NAME");
        String description = JDBCUtils.safeGetString(dbResult, "REMARKS");
        return new GBase8sSynonym(container, name, description, dbResult);
    }

    @Override
    public GenericTableColumn createTableColumnImpl(@NotNull DBRProgressMonitor monitor,
            @Nullable JDBCResultSet dbResult, @NotNull GenericTableBase table, String columnName, String typeName,
            int valueType, int sourceType, int ordinalPos, long columnSize, long charLength, Integer scale,
            Integer precision, int radix, boolean notNull, String remarks, String defaultValue, boolean autoIncrement,
            boolean autoGenerated) throws DBException {
        return new GBase8sTableColumn(table, columnName, typeName, valueType, sourceType, ordinalPos, columnSize,
                charLength, scale, precision, radix, notNull, remarks, defaultValue, autoIncrement, autoGenerated);
    }

    /**
     * Table/View
     */
    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(
        @NotNull GenericStructContainer container, @Nullable String tableName,
        @Nullable String tableType, @Nullable JDBCResultSet dbResult) {
        if (tableType != null && isView(tableType)) {
            return new GenericView(container, tableName, tableType, dbResult);
        }
        return new GBase8sTable(container, tableName, tableType, dbResult);
    }

    /**
     * Table Trigger
     */
    @NotNull
    @Override
    public GenericTableTrigger createTableTriggerImpl(@NotNull JDBCSession session,
            @NotNull GenericStructContainer container, @NotNull GenericTableBase genericTableBase, String triggerName,
            @NotNull JDBCResultSet resultSet) {
        if (CommonUtils.isEmpty(triggerName)) {
            triggerName = JDBCUtils.safeGetString(resultSet, "TRIGGER_NAME");
        }
        if (triggerName == null) {
            return null;
        }
        triggerName = triggerName.trim();
        return new GBase8sTableTrigger(genericTableBase, triggerName, resultSet);
    }

    /**
     * The body of the routine's {@code sysprocedures} row, by the {@code procid} the routine list read: the routine name alone
     * has a row for each routine of an overloaded name. A routine not read from the catalog takes the row chosen by its
     * specific name ({@link #getCatalogProcedureRow}).
     */
    @Override
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        long procId = getProcId(sourceObject);
        if (procId == 0) {
            procId = Long.parseLong(getCatalogProcedureRow(monitor, sourceObject, readSysProcedureRows(monitor, sourceObject, "procid"))[1].trim());
        }
        return GBase8sUtils.getProcedureSource(monitor, sourceObject, procId);
    }

    /**
     * Routines of one name differ by their argument types: a bare name is refused while the name is overloaded.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * The routine with the argument types the server keeps for it ({@code paramtypes} of its {@code sysprocedures} row), the
     * row of the routine's {@code procid}, or chosen by its specific name ({@link #getCatalogProcedureSignature}).
     */
    @NotNull
    @Override
    public String getProcedureSignature(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        return getCatalogProcedureSignature(monitor, procedure, readSysProcedureRows(monitor, procedure, "paramtypes::LVARCHAR"));
    }

    /**
     * The {@code sysprocedures} rows of the routine's owner and name for {@link #getCatalogProcedureRow}: {specific name (null
     * where empty), the column}. Only the row of the routine's {@code procid} where the routine list read one. In Oracle mode
     * (the driver's default) the schema of this model is a database, not an owner: no owner condition there.
     */
    @NotNull
    private static List<String[]> readSysProcedureRows(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure,
        @NotNull String column
    ) throws DBException {
        long procId = getProcId(procedure);
        GenericSchema schema = procedure.getSchema();
        String owner = schema == null || GBase8sUtils.isOracleSqlMode(procedure.getDataSource().getContainer()) ? null : schema.getName();
        List<String[]> rows = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, procedure, "Read routine arguments");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT specificname, " + column + " FROM sysprocedures WHERE procname=?" + (owner == null ? "" : " AND owner=?") +
                     (procId == 0 ? "" : " AND procid=" + procId))) {
            dbStat.setString(1, procedure.getName());
            if (owner != null) {
                dbStat.setString(2, owner);
            }
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    // Not the safe getters: an argument list that fails to read must not name the routine without arguments
                    rows.add(new String[]{CommonUtils.nullIfEmpty(CommonUtils.trim(dbResult.getString(1))), dbResult.getString(2)});
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, procedure.getDataSource());
        }
        return rows;
    }

    private static long getProcId(@NotNull GenericProcedure procedure) {
        return procedure instanceof GBase8sProcedure gbaseProcedure ? gbaseProcedure.getProcId() : 0;
    }

    @Override
    public String getTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase sourceObject,
            @NotNull Map<String, Object> options) throws DBException {
        String tableDDL = super.getTableDDL(monitor, sourceObject, options);
        // Triggers, Serials
        return tableDDL + GBase8sUtils.getTriggerDDL(monitor, sourceObject);
    }

    @Override
    public String getTriggerDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTrigger trigger)
            throws DBException {
        return GBase8sUtils.getTriggerDDL(monitor, trigger);
    }

    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject,
            @NotNull Map<String, Object> options) throws DBException {
        return GBase8sUtils.getViewDDL(monitor, sourceObject);
    }

    //////////////////////////////////////////////////////
    // Constraints

    public JDBCStatement prepareUniqueConstraintsLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase forParent) throws SQLException, DBException {
        String tableName = forParent == null ? owner.getDataSource().getAllObjectsPattern()
                : JDBCUtils.escapeWildCards(session, forParent.getName());
        String catalog = owner.getCatalog() == null ? null : owner.getCatalog().getName();
        String schema = owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null
                : JDBCUtils.escapeWildCards(session, owner.getSchema().getName());
        boolean isOracleMode = GBase8sUtils.isOracleSqlMode(owner.getDataSource().getContainer());
        String ownerPattern = """
                %s%s""".formatted(isOracleMode ? schema : catalog, isOracleMode ? "." : ":");
        String sql = """
                SELECT
                    t.tabname AS TABLE_NAME,
                    c.constrname AS CONSTRAINT_NAME,
                    c.constrtype AS CONSTRAINT_TYPE,
                    c.idxname AS INDEX_NAME,
                    c.constrname AS PK_NAME,
                    col.colname AS COLUMN_NAME,
                    trim(ck.checktext) AS CHECK_TEXT,
                    CASE WHEN c.constrtype != 'C' THEN ROW_NUMBER() OVER (PARTITION BY c.tabid, c.constrname ORDER BY col.colno) ELSE NULL END AS KEY_SEQ
                FROM (
                    SELECT constrid, constrname, tabid, constrtype, idxname
                    FROM %ssysconstraints 
                    WHERE constrtype IN ('U', 'P', 'C')
                ) c
                LEFT JOIN %ssystables t ON c.tabid = t.tabid
                LEFT JOIN (
                    SELECT constrid, checktext
                    FROM %ssyschecks 
                    WHERE type IN ('T') AND seqno = 0
                ) ck ON c.constrid = ck.constrid
                LEFT JOIN %ssyscoldepend cd ON c.constrid = cd.constrid
                LEFT JOIN %ssysindexes i ON c.idxname = i.idxname
                LEFT JOIN %ssyscolumns col ON c.tabid = col.tabid
                WHERE
                    t.tabname = ?
                    AND (
                        col.colno IN (
                            i.part1, i.part2, i.part3, i.part4, i.part5, i.part6, 
                            i.part7, i.part8, i.part9, i.part10, i.part11, i.part12, 
                            i.part13, i.part14, i.part15, i.part16
                        ) 
                        OR (c.constrtype = 'C' AND col.colno = cd.colno)
                    )
                ORDER BY col.tabid, c.constrid, KEY_SEQ;
                """.formatted(ownerPattern, ownerPattern, ownerPattern, ownerPattern, ownerPattern, ownerPattern);
        JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, tableName);
        return dbStat;
    }

    @NotNull
    public GBase8sUniqueKey createConstraintImpl(
        @NotNull GenericTableBase table,
        String constraintName,
        DBSEntityConstraintType constraintType,
        JDBCResultSet dbResult,
        boolean persisted) {
        if (dbResult == null || !constraintType.isUnique()) {
            String checkText = dbResult != null ? JDBCUtils.safeGetString(dbResult, GBase8sConstants.CHECK_CLAUSE)
                    : null;
            return new GBase8sCheckConstraint(table, constraintName, null, constraintType, checkText, persisted);
        }
        return new GBase8sUniqueKey(table, constraintName, null, constraintType, persisted);
    }

    @Override
    public DBSEntityConstraintType getUniqueConstraintType(@NotNull JDBCResultSet dbResult) throws DBException, SQLException {
        String constraintType = JDBCUtils.safeGetString(dbResult, GBase8sConstants.CONSTRAINT_TYPE);
        if (constraintType == null) {
            log.warn("Can't get column '" + GBase8sConstants.CONSTRAINT_TYPE + "': No such column name");
            return DBSEntityConstraintType.PRIMARY_KEY;
        }
        switch (constraintType) {
        case GBase8sConstants.CONSTRAINT_TYPE_UNIQUE_KEY:
            return DBSEntityConstraintType.UNIQUE_KEY;
        case GBase8sConstants.CONSTRAINT_TYPE_CHECK:
            return DBSEntityConstraintType.CHECK;
        default:
            return DBSEntityConstraintType.PRIMARY_KEY;
        }
    }

    public boolean supportsUniqueKeys() {
        return true;
    }

    public boolean supportsCheckConstraints() {
        return true;
    }

    @Override
    public void loadProcedures(@NotNull DBRProgressMonitor monitor, @NotNull GenericObjectContainer container)
            throws DBException {

        GenericDataSource dataSource = container.getDataSource();
        GenericMetaObject procObject = dataSource.getMetaObject(GenericConstants.OBJECT_PROCEDURE);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load procedures")) {
            if (hasProcedureSupport()) {
                // Read procedures/functions
                String sql = """
                        SELECT procid, procname, isproc, specificname, type, procflags, paramtypes::LVARCHAR AS columntypenames, mode
                        FROM sysprocedures
                        """;
                try (JDBCPreparedStatement dbState = session.prepareStatement(sql);
                     JDBCResultSet dbResult = dbState.executeQuery()) {
                    while (dbResult.next()) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        String procedureName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, "procname");
                        String specificName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, "specificname");
                        String isProc = GenericUtils.safeGetString(procObject, dbResult, "isproc");
                        String procType = GenericUtils.safeGetString(procObject, dbResult, "type");
                        // procedureType ( 0:Procedure/Function 1:Package Specification, 2:Package Body,
                        // 3:Stored Procedure, 4:Stored Function )
                        if (!"0".equalsIgnoreCase(procType)) {
                            continue;
                        }
                        // Every row is a routine of its own: routines of one name differ by their argument types
                        long procId = GenericUtils.safeGetLong(procObject, dbResult, "procid");
                        DBSProcedureType procedureType = switch (isProc) {
                        case "t" -> DBSProcedureType.PROCEDURE;
                        case "f" -> hasFunctionSupport() ? DBSProcedureType.FUNCTION : DBSProcedureType.UNKNOWN;
                        case "u" -> DBSProcedureType.PROCEDURE;
                        default -> DBSProcedureType.UNKNOWN;
                        };
                        if (CommonUtils.isEmpty(specificName)) {
                            specificName = procedureName;
                        }

                        final GenericProcedure procedure = new GBase8sProcedure(container, procedureName, specificName, null,
                                procedureType,
                                DBSProcedureType.FUNCTION.equals(procedureType) ? GenericFunctionResultType.TABLE : null,
                                procId);
                        container.addProcedure(procedure);
                    }
                }
            }

        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    @Override
    public List<GBase8sTableTrigger> loadTriggers(
        @NotNull DBRProgressMonitor monitor, @NotNull GenericStructContainer container,
        @Nullable GenericTableBase table) throws DBException {
        assert table != null;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Read triggers")) {
            String query = "SELECT T1.trigname FROM systriggers AS T1, systables AS T2 WHERE T2.tabid = T1.tabid AND T2.tabname = ?";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
                dbStat.setString(1, table.getName());
                List<GBase8sTableTrigger> result = new ArrayList<>();

                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String name = JDBCUtils.safeGetString(dbResult, 1);
                        if (name == null) {
                            continue;
                        }
                        result.add(new GBase8sTableTrigger(table, name.trim(), dbResult));
                    }
                }
                return result;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, container.getDataSource());
        }
    }

    @Override
    public JDBCStatement prepareSynonymsLoadStatement(@NotNull JDBCSession session,
            @NotNull GenericStructContainer container) throws SQLException {
        return prepareTSObjectLoadStatement(session, container, null, "%", VALID_SYNONYM_TYPES);
    }

    @Override
    public JDBCStatement prepareTableLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase object, @Nullable String objectName) throws SQLException {
        return prepareTSObjectLoadStatement(session, owner, object, objectName, VALID_TABLE_TYPES);
    }

    @Override
    public JDBCStatement prepareTableColumnLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase forTable) throws SQLException {
        String tableName = forTable == null ? owner.getDataSource().getAllObjectsPattern()
                : JDBCUtils.escapeWildCards(session, forTable.getName());
        String catalog = owner.getCatalog() == null ? null : owner.getCatalog().getName();
        String schema = owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null
                : JDBCUtils.escapeWildCards(session, owner.getSchema().getName());
        boolean isOracleMode = GBase8sUtils.isOracleSqlMode(owner.getDataSource().getContainer());
        String ownerPattern = "%s%s".formatted(isOracleMode ? schema : catalog, isOracleMode ? "." : ":");
        String expressionDefault = hasReadDefaultStr(session)
                ? "read_defaultstr(c.tabid, c.colno, c.coltype, c.collength, c.extended_id)::VARCHAR(32731)"
                : "null::VARCHAR(32731)";
        String sql = """
                SELECT
                    t.tabname::VARCHAR(128) AS TABLE_NAME,
                    c.colname::VARCHAR(128) AS COLUMN_NAME,
                    get_data_type(c.coltype, c.extended_id, 0)::SMALLINT AS DATA_TYPE,
                    0::SMALLINT AS SOURCE_DATA_TYPE,
                    schema_coltypename(c.coltype, c.extended_id)::VARCHAR(128) AS TYPE_NAME,
                    schema_precision(c.coltype, c.extended_id, c.collength)::INTEGER AS COLUMN_SIZE,
                    schema_numscale(c.coltype, c.collength)::INTEGER AS DECIMAL_DIGITS,
                    schema_numprecradix(c.coltype)::INTEGER AS NUM_PREC_RADIX,
                    CASE d.type
                        WHEN 'L' THEN get_default_value(c.coltype, c.extended_id, c.collength, d.default::lvarchar(256))::VARCHAR(254)
                        WHEN 'E' THEN %s
                        WHEN 'C' THEN 'current' || replace(get_colname(c.coltype, c.collength, c.extended_id, 1), schema_coltypename(c.coltype, c.extended_id), '')::VARCHAR(254)
                        WHEN 'S' THEN 'dbservername'::VARCHAR(254)
                        WHEN 'U' THEN 'user'::VARCHAR(254)
                        WHEN 'T' THEN 'today'::VARCHAR(254)
                        WHEN 'N' THEN 'null'::VARCHAR(10)
                        ELSE null::VARCHAR(254)
                    END AS COLUMN_DEF,
                    cc.comments AS REMARKS,
                    schema_isnullable(c.coltype)::INTEGER AS NULLABLE,
                    schema_nullable(c.coltype)::VARCHAR(3) AS ISNULLABLE,
                    c.coltype::INTEGER AS SQL_DATA_TYPE,
                    schema_datetype(c.coltype, c.collength)::INTEGER AS DB_DATA_TYPE,
                    schema_charlen(c.coltype, c.extended_id, c.collength)::INTEGER AS CHAR_OCTET_LENGTH,
                    c.colno::integer AS ORDINAL_POSITION,
                    schema_isautoincr(c.coltype)::VARCHAR(3) AS IS_AUTOINCREMENT,
                    null::VARCHAR(254) AS IS_GENERATEDCOLUMN,
                    c.extended_id::INTEGER AS EXTENDED_ID,
                    c.colattr::INTEGER AS COLATTR,
                    c.coltype
                FROM
                    %ssystables t,
                    OUTER %ssysdefaults d,
                    %ssyscolumns c,
                    OUTER %ssyscolcomms cc
                WHERE
                    t.tabid = c.tabid
                    AND d.tabid = t.tabid
                    AND c.colno = d.colno
                    AND t.tabid = cc.tabid
                    AND c.colno = cc.colno
                    AND t.tabname = ?
                """
                .formatted(expressionDefault, ownerPattern, ownerPattern, ownerPattern, ownerPattern);
        JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, tableName);
        return dbStat;
    }

    private synchronized boolean hasReadDefaultStr(@NotNull JDBCSession session) {
        if (this.readDefaultStrAvailable == null) {
            try {
                try (JDBCPreparedStatement dbStat = session.prepareStatement("""
                        SELECT FIRST 1 1
                        FROM sysprocedures
                        WHERE LOWER(procname) = 'read_defaultstr'
                          AND isproc = 'f'
                        """);
                     JDBCResultSet dbResult = dbStat.executeQuery()) {
                    this.readDefaultStrAvailable = dbResult.next();
                }
            } catch (SQLException e) {
                this.readDefaultStrAvailable = false;
                log.debug("Can't detect read_defaultstr availability", e);
            }
        }
        return Boolean.TRUE.equals(this.readDefaultStrAvailable);
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableTriggersLoadStatement(@NotNull JDBCSession session,
            @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws SQLException {
        String query = """
                SELECT T1.trigname as TRIGGER_NAME, T1.*, T2.tabname AS OWNER
                FROM systriggers AS T1, systables AS T2
                WHERE T2.tabid = T1.tabid
                %s
                """.formatted(table != null ? "AND T2.tabname = ?" : "");
        JDBCPreparedStatement dbStat = session.prepareStatement(query);
        if (table != null) {
            dbStat.setString(1, table.getName());
        }
        return dbStat;
    }

    JDBCStatement prepareTSObjectLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase object, @Nullable String objectName, @Nullable String[] types)
            throws SQLException {
        String tableNamePattern;
        if (object == null && objectName == null) {
            final DBSObjectFilter tableFilters = session.getDataSource().getContainer()
                    .getObjectFilter(GenericTable.class, owner, false);

            if (tableFilters != null && tableFilters.hasSingleMask()) {
                tableNamePattern = tableFilters.getSingleMask();
                if (!CommonUtils.isEmpty(tableNamePattern)) {
                    tableNamePattern = SQLUtils.makeSQLLike(tableNamePattern);
                }
            } else {
                tableNamePattern = owner.getDataSource().getAllObjectsPattern();
            }
        } else {
            tableNamePattern = JDBCUtils.escapeWildCards(session, (object != null ? object.getName() : objectName));
        }

        String catalog = owner.getCatalog() == null ? null : owner.getCatalog().getName();
        String schema = owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null
                : JDBCUtils.escapeWildCards(session, owner.getSchema().getName());
        boolean isOracleMode = GBase8sUtils.isOracleSqlMode(owner.getDataSource().getContainer());
        String ownerPattern = "%s%s".formatted(isOracleMode ? schema : catalog, isOracleMode ? "." : ":");
        String sql = """
                SELECT t.tabid, t.tabname AS TABLE_NAME, t.owner AS
                    %s,
                    CASE
                        WHEN t.tabtype = 'T' AND t.tabid <= (SELECT tabid FROM systables WHERE trim(tabname) = 'VERSION') THEN 'SYSTEM TABLE'
                        WHEN t.tabtype = 'V' AND t.tabid <= (SELECT tabid FROM systables WHERE trim(tabname) = 'VERSION') THEN 'SYSTEM VIEW'
                        WHEN t.tabtype = 'T' THEN 'TABLE'
                        WHEN t.tabtype = 'V' THEN 'VIEW'
                        ELSE 'SYNONYM'
                    END AS TABLE_TYPE,
                    c.comments AS REMARKS
                FROM %ssystables t
                LEFT JOIN %ssyscomms c ON t.tabid = c.tabid
                WHERE t.tabname LIKE ?
                %s
                """
                .formatted(isOracleMode ? "TABLE_SCHEM" : "TABLE_CATALOG", ownerPattern, ownerPattern,
                        (types != null
                                ? " AND t.tabtype IN (" + String.join(", ", Collections.nCopies(types.length, "?"))
                                        + ")"
                                : ""));
        JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        int paramIndex = 1;
        dbStat.setString(paramIndex++, tableNamePattern);
        if (types != null) {
            for (String type : types) {
                dbStat.setString(paramIndex++, type);
            }
        }
        return dbStat;
    }

    @Override
    public boolean supportNestedForeignKeys() {
        return false;
    }

    @Override
    public boolean supportsSynonyms(@NotNull GenericDataSource dataSource) {
        return false;
    }

    @Override
    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @Override
    public boolean hasFunctionSupport() {
        return true;
    }

    @Override
    public boolean isTableCommentEditable() {
        return true;
    }

    @Override
    public boolean isTableColumnCommentEditable() {
        return true;
    }

    @Override
    public boolean isTrimObjectNames() {
        return true;
    }
}
