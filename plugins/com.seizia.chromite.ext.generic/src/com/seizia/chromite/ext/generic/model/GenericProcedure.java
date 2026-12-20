/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.generic.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPUniqueObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.struct.AbstractProcedure;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GenericProcedure
 *
 * 설계: 함수 매개변수는 JDBC 4의 {@code getFunctionColumns}로 읽는다. 그 메서드가 없는 드라이버(JDBC 3.0)만 같은 catch에서
 * {@code getProcedureColumns}로 읽고, 행의 종류 값은 그 메서드의 상수(procedureColumn*)로 해석한다. 메서드가 있는 드라이버는 catch에
 * 들어가지 않으므로 전과 같다.
 * 정의는 메타 모델({@code getProcedureDDL})이 서버에서 읽은 글을 {@code source}에 둔다. DDL 생성기와 Modify가 새로 읽기
 * ({@link DBPScriptObject#OPTION_REFRESH})를 청하면 그 글을 버리고 다시 읽는다. 그러지 않으면 다른 연결이 루틴을 바꾸거나 지운 뒤에도
 * 노드를 새로 고칠 때까지 처음 읽은 글(메타 모델이 돌려준 자리 글 포함)이 보였다. 드라이버가 목록 행에서 넣은 글과 편집기가 넣은 글
 * ({@link #setSource})은 서버에서 다시 읽을 수 있는 글이 아니어서 버리지 않는다(드라이버마다 전과 같음).
 * 매개변수는 컨테이너 잠금 안에서 한 번만 읽는다({@link #getParameters}). 한 읽기가 같은 이름의 루틴(겹쳐 쓴 루틴) 모두에 행을 나누어
 * 주므로 루틴마다 잠그면 겹쳐 쓴 루틴들을 동시에 읽는 작업들이 서로의 목록에 행을 또 붙인다. 컨테이너 잠금은 루틴 목록을 읽고 새로
 * 고칠 때의 잠금이기도 해서({@link GenericObjectContainer}), 읽는 사이에 목록이 바뀌지 않고 잠금 순서도 하나다. 같은 메타데이터
 * 연결로 읽으므로 잃는 동시성은 적다. 읽었는지는 목록이 아니라 표시({@code parametersRead})로 알아, 행이 없는 루틴도 다시 읽지 않고
 * 다른 작업이 채우는 중인 목록을 받지 않는다.
 * 행은 그 행의 특정 이름({@code SPECIFIC_NAME})이 가리키는 루틴에 준다. 같은 이름의 루틴들이 저마다 다른 특정 이름을 가질 때(PostgreSQL
 * {@code f_<oid>})만 그렇게 하고, 그 읽기는 자기와 행을 받은 루틴만 읽은 것으로 표시한다. 행을 내지 않은 다른 루틴(다른 메서드로만 행이
 * 나오는 같은 이름의 프로시저 등)은 자기 차례에 읽는다. 특정 이름이 없거나 겹치는 루틴, 행에 어느 루틴의 특정 이름도 없는
 * 드라이버(Microsoft SQL Server 드라이버는 그 열이 없다)는 전처럼 위치가 줄면 다음 루틴으로 나누고(그런 행부터 끝까지), 같은 이름의 루틴
 * 모두를 읽은 것으로 표시한다.
 * 컨테이너의 목록에 없는 루틴(지우기 명령이 모델에서 먼저 뺀 루틴. 그 DROP 글은 뺀 뒤에 매개변수로 서명을 쓴다)은 혼자 읽고 자기 특정
 * 이름의 행만 받는다. 목록의 같은 이름 루틴은 건드리지 않는다. 특정 이름이 없거나 목록의 같은 이름 루틴과 같으면(특정 이름 자리에 루틴 이름을
 * 쓰는 드라이버) 행을 가를 수 없어 전처럼 오류다.
 *
 * 변경 이력:
 * - 2026-11-14 Chromite: {@code getFunctionColumns}가 없는 드라이버(ShardSphere 5.1.9, JDBC 3.0)에서 함수 매개변수를 읽을 때
 *   {@code AbstractMethodError}가 사용자에게 보였다. {@code AbstractMethodError}·{@code SQLFeatureNotSupportedException}이면
 *   {@code getProcedureColumns}로 읽는다(앱 변경 #113, docs/chromite/drivers.md "ShardSphere")
 * - 2026-12-20 Chromite: 메타 모델이 읽은 정의는 새로 읽기 옵션이면 서버에서 다시 읽음
 *   (결함 540, docs/chromite/table-ddl-read-errors.md "Generic 모델의 정의").
 * - 2026-12-20 Chromite: 매개변수를 컨테이너 잠금 안에서 한 번만 읽음. 여러 작업이 처음 함께 읽으면 매개변수가 겹쳐 들어갔고(매개변수 3개인
 *   함수가 24개), 채우는 중인 목록을 읽던 작업은 {@code ConcurrentModificationException}을 냈다 (결함 619, docs/chromite/model-fixes.md
 *   "일반 모델의 루틴 매개변수 동시 읽기")
 * - 2026-12-21 Chromite: 매개변수 행을 특정 이름으로 루틴에 나눔. 위치로만 나누어, 겹쳐 쓴 함수가 하나만 목록에 있으면 그 하나가 모든
 *   함수의 매개변수를 가졌다(함수 넷이면 10행) (결함 624, docs/chromite/model-fixes.md "일반 모델의 겹쳐 쓴 함수")
 * - 2026-12-21 Chromite: 목록에 없는 루틴은 자기 특정 이름의 행만 혼자 읽음. 지우기 명령이 루틴을 목록에서 뺀 뒤에 DROP 글의 서명을 읽으면
 *   "not found in container" 오류였고, 관리자는 인수 없는 이름을 썼다 (결함 628, docs/chromite/model-fixes.md "일반 PostgreSQL 모델의
 *   루틴 지우기")
 */
public class GenericProcedure extends AbstractProcedure<GenericDataSource, GenericStructContainer>
    implements GenericScriptObject, DBPUniqueObject, DBPRefreshableObject
{
    private static final Log log = Log.getLog(GenericProcedure.class);
    private static final Pattern PATTERN_COL_NAME_NUMERIC = Pattern.compile("\\$?([0-9]+)");

    private String specificName;
    private final DBSProcedureType procedureType;
    private List<GenericProcedureParameter> columns;
    // The parameters have been read (also by the read of another routine of the name); read without the lock
    private volatile boolean parametersRead;
    private String source;
    // The source was read through the meta model (getProcedureDDL): a refresh reads it again
    private boolean sourceRead;
    private GenericFunctionResultType functionResultType;

    public GenericProcedure(
        GenericStructContainer container,
        String procedureName,
        String specificName,
        String description,
        DBSProcedureType procedureType,
        GenericFunctionResultType functionResultType)
    {
        super(container, true, procedureName, description);
        this.procedureType = procedureType;
        this.functionResultType = functionResultType;
        this.specificName = specificName;
    }

    public GenericProcedure(
        GenericStructContainer container,
        String name,
        String description,
        DBSProcedureType procedureType,
        String source,
        boolean persisted
    ) {
        super(container, persisted, name, description);
        this.procedureType = procedureType;
        this.source = source;
    }

    @Nullable
    @Property(viewable = true, order = 3, labelProvider = GenericCatalog.CatalogNameTermProvider.class)
    public GenericCatalog getCatalog()
    {
        return getContainer().getCatalog();
    }

    @Property(viewable = true, labelProvider = GenericSchema.SchemaNameTermProvider.class, order = 4)
    public GenericSchema getSchema()
    {
        return getContainer().getSchema();
    }

    @Property(viewable = true, order = 5)
    public GenericPackage getPackage()
    {
        return getContainer() instanceof GenericPackage ? (GenericPackage) getContainer() : null;
    }

    @Override
    @Property(viewable = true, order = 6)
    public DBSProcedureType getProcedureType()
    {
        return procedureType;
    }

    @Property(viewable = true, order = 7)
    public GenericFunctionResultType getFunctionResultType() {
        return functionResultType;
    }

    @Nullable
    @Override
    public Collection<GenericProcedureParameter> getParameters(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        if (!parametersRead) {
            // The container's lock: a read fills every routine of the name (see loadProcedureColumns)
            synchronized (getContainer()) {
                if (!parametersRead) {
                    // Nothing of a read that failed half way stays in the list
                    columns = null;
                    loadProcedureColumns(monitor);
                    if (columns == null) {
                        columns = new ArrayList<>();
                    }
                    parametersRead = true;
                }
            }
        }
        return columns;
    }

    /**
     * Reads the parameters of every routine of this name in the container (overloads) in one query and gives each routine its
     * rows. Runs under the container's lock, which its routine list is read and refreshed under too. A routine whose
     * parameters were read already keeps them; the others start empty. When every routine of the name has a specific name of
     * its own, a row goes to the routine its SPECIFIC_NAME names, and this routine and the ones that got rows are read when
     * this read ends; otherwise rows are split by position and every routine of the name is read. A routine that is not in
     * the container's list (a pending delete took it out) reads alone and takes the rows of its own specific name only.
     */
    public void loadProcedureColumns(DBRProgressMonitor monitor) throws DBException
    {
        synchronized (getContainer()) {
            if (!parametersRead) {
                readProcedureColumns(monitor);
            }
        }
    }

    private void readProcedureColumns(DBRProgressMonitor monitor) throws DBException
    {
        Collection<? extends GenericProcedure> procedures = getContainer().getProcedures(monitor, getName());
        // Not in the container's list: the model dropped it (a delete command removes the routine from the list at once, and
        // the DROP that names it with its parameters is written after that). Read alone, it takes only the rows of its own
        // specific name; the routines of the name in the list are left to their own reads. A specific name that a listed
        // routine of the name shares (a driver that writes the routine name there) does not tell its rows apart.
        boolean alone = procedures == null || !procedures.contains(this);
        if (alone) {
            boolean ownRows = !CommonUtils.isEmpty(specificName);
            if (ownRows && procedures != null) {
                for (GenericProcedure listed : procedures) {
                    ownRows &= !specificName.equals(listed.specificName);
                }
            }
            if (!ownRows) {
                throw new DBException("Internal error - cannot read columns for procedure '" + getName() + "' because its not found in container");
            }
            procedures = List.of(this);
        }
        for (GenericProcedure overload : procedures) {
            if (!overload.parametersRead) {
                overload.columns = null;
            }
        }
        Iterator<? extends GenericProcedure> procIter = procedures.iterator();
        GenericProcedure procedure = null;
        Map<String, GenericProcedure> bySpecificName = getRoutinesBySpecificName(procedures);
        // The routines that got rows by their specific names; a row split by position makes the rest of the read positional
        Set<GenericProcedure> named = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean positional = bySpecificName == null;

        final GenericMetaObject pcObject = getDataSource().getMetaObject(GenericConstants.OBJECT_PROCEDURE_COLUMN);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load procedure columns")) {
            // getProcedureColumns rows use the procedureColumn* kinds, getFunctionColumns rows the functionColumn* kinds
            boolean procedureColumns = DBSProcedureType.PROCEDURE == procedureType;
            JDBCResultSet functionColumns = null;
            if (!procedureColumns) {
                try {
                    functionColumns = session.getMetaData().getFunctionColumns(
                        getCatalog() == null ? null : getCatalog().getName(),
                        getSchema() == null ? null : JDBCUtils.escapeWildCards(session, getSchema().getName()),
                        JDBCUtils.escapeWildCards(session, getName()),
                        getDataSource().getAllObjectsPattern()
                    );
                } catch (AbstractMethodError | SQLFeatureNotSupportedException e) {
                    // A driver without the JDBC 4 method (a JDBC 3.0 driver such as ShardSphere 5.1.9): JDBC 3.0 lists
                    // function parameters with getProcedureColumns
                    log.debug("Driver has no getFunctionColumns, reading the parameters of '" + getName() + "' as procedure columns", e);
                    procedureColumns = true;
                }
            }
            final JDBCResultSet dbResult = !procedureColumns ? functionColumns : session.getMetaData().getProcedureColumns(
                getCatalog() == null ?
                    this.getPackage() == null || !this.getPackage().isNameFromCatalog() ?
                        null :
                        this.getPackage().getName() :
                    getCatalog().getName(),
                getSchema() == null ? null : JDBCUtils.escapeWildCards(session, getSchema().getName()),
                JDBCUtils.escapeWildCards(session, getName()),
                getDataSource().getAllObjectsPattern()
            );
            try {
                int previousPosition = -1;
                while (dbResult.next()) {
                    String columnName = GenericUtils.safeGetString(pcObject, dbResult, JDBCConstants.COLUMN_NAME);
                    int columnTypeNum = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.COLUMN_TYPE);
                    int valueType = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.DATA_TYPE);
                    String typeName = GenericUtils.safeGetString(pcObject, dbResult, JDBCConstants.TYPE_NAME);
                    int columnSize = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.LENGTH);
                    boolean notNull = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.NULLABLE) == DatabaseMetaData.procedureNoNulls;
                    int scale = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.SCALE);
                    int precision = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.PRECISION);
                    //int radix = GenericUtils.safeGetInt(dbResult, JDBCConstants.RADIX);
                    String remarks = GenericUtils.safeGetString(pcObject, dbResult, JDBCConstants.REMARKS);
                    int position = GenericUtils.safeGetInt(pcObject, dbResult, JDBCConstants.ORDINAL_POSITION);
                    DBSProcedureParameterKind parameterType = getParameterKind(columnTypeNum, procedureColumns);
                    if (CommonUtils.isEmpty(columnName) && parameterType == DBSProcedureParameterKind.RETURN) {
                        columnName = "RETURN";
                    }
                    if (position == 0) {
                        // Some drivers do not return ordinal position (PostgreSQL) but
                        // position is contained in column name
                        Matcher numberMatcher = PATTERN_COL_NAME_NUMERIC.matcher(columnName);
                        if (numberMatcher.matches()) {
                            position = Integer.parseInt(numberMatcher.group(1));
                        }
                    }

                    GenericProcedure target = null;
                    if (!positional) {
                        String rowSpecificName = GenericUtils.safeGetStringTrimmed(pcObject, dbResult, JDBCConstants.SPECIFIC_NAME);
                        target = rowSpecificName == null ? null : bySpecificName.get(rowSpecificName);
                        if (alone && target == null) {
                            if (rowSpecificName == null) {
                                throw new DBException("Cannot read the parameters of '" + getName() + "': the driver names no routine for them");
                            }
                            // A row of another routine of the name
                            continue;
                        }
                    }
                    if (target != null) {
                        named.add(target);
                    } else {
                        // A row the driver names no routine of the name for (no SPECIFIC_NAME column, as Microsoft's SQL
                        // Server driver, or another form of it): this row and the rest are split by position
                        positional = true;
                        if (procedure == null || (previousPosition >= 0 && position <= previousPosition && procIter.hasNext())) {
                            procedure = procIter.next();
                        }
                        target = procedure;
                        previousPosition = position;
                    }
                    GenericProcedureParameter column = new GenericProcedureParameter(
                        target,
                        columnName,
                        typeName,
                        valueType,
                        position,
                        columnSize,
                        scale, precision, notNull,
                        remarks,
                        parameterType);

                    if (!target.parametersRead) {
                        target.addColumn(column);
                    }
                }
            } finally {
                dbResult.close();
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        // Read for every routine of the name (split by position) or for this one and the ones its rows named: none of them
        // reads them again (and adds them twice) when its parameters are asked for
        for (GenericProcedure overload : procedures) {
            if (!overload.parametersRead && (positional || overload == this || named.contains(overload))) {
                if (overload.columns == null) {
                    overload.columns = new ArrayList<>();
                }
                overload.parametersRead = true;
            }
        }
    }

    /**
     * The routines of one name by their specific names, or null if a routine has none or two share one: their rows cannot be
     * told apart by it then.
     */
    @Nullable
    private static Map<String, GenericProcedure> getRoutinesBySpecificName(@NotNull Collection<? extends GenericProcedure> procedures) {
        Map<String, GenericProcedure> result = new HashMap<>();
        for (GenericProcedure procedure : procedures) {
            if (CommonUtils.isEmpty(procedure.specificName) || result.put(procedure.specificName, procedure) != null) {
                return null;
            }
        }
        return result;
    }

    @NotNull
    private DBSProcedureParameterKind getParameterKind(int columnTypeNum, boolean procedureColumns) {
        DBSProcedureParameterKind parameterType;
        if (procedureColumns) {
            parameterType = switch (columnTypeNum) {
                case DatabaseMetaData.procedureColumnIn -> DBSProcedureParameterKind.IN;
                case DatabaseMetaData.procedureColumnInOut -> DBSProcedureParameterKind.INOUT;
                case DatabaseMetaData.procedureColumnOut -> DBSProcedureParameterKind.OUT;
                case DatabaseMetaData.procedureColumnReturn -> DBSProcedureParameterKind.RETURN;
                case DatabaseMetaData.procedureColumnResult -> DBSProcedureParameterKind.RESULTSET;
                default -> DBSProcedureParameterKind.UNKNOWN;
            };
        } else {
            parameterType = switch (columnTypeNum) {
                case DatabaseMetaData.functionColumnIn -> DBSProcedureParameterKind.IN;
                case DatabaseMetaData.functionColumnInOut -> DBSProcedureParameterKind.INOUT;
                case DatabaseMetaData.functionColumnOut -> DBSProcedureParameterKind.OUT;
                case DatabaseMetaData.functionReturn -> DBSProcedureParameterKind.RETURN;
                case DatabaseMetaData.functionColumnResult -> DBSProcedureParameterKind.RESULTSET;
                default -> DBSProcedureParameterKind.UNKNOWN;
            };
        }
        return parameterType;
    }

    public void addColumn(GenericProcedureParameter column)
    {
        if (this.columns == null) {
            this.columns = new ArrayList<>();
        }
        this.columns.add(column);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getCatalog(),
            getSchema(),
            this);
    }

    @NotNull
    @Override
    public String getUniqueName()
    {
        return CommonUtils.isEmpty(specificName) ? getName() : specificName;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
        this.sourceRead = false;
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator and Modify ask for one) reads the server's current definition: another session may
        // have changed or dropped the routine since it was read
        if (sourceRead && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            source = null;
        }
        if (source == null) {
            source = getDataSource().getMetaModel().getProcedureDDL(monitor, this);
            sourceRead = true;
        }
        return source;
    }

    @NotNull
    public String getProcedureSignature(DBRProgressMonitor monitor, boolean showParamNames) throws DBException {
        return getFullyQualifiedName(DBPEvaluationContext.DML) + "(" + makeSignature(monitor, showParamNames) + ")";
    }

    private String makeSignature(DBRProgressMonitor monitor, boolean showParamNames) throws DBException {
        Collection<GenericProcedureParameter> parameters = getParameters(monitor);
        if (!CommonUtils.isEmpty(parameters)) {
            StringBuilder paramsSignature = new StringBuilder(64);
            boolean hasParam = false;
            for (GenericProcedureParameter param : parameters) {
                if (param.getParameterKind() != DBSProcedureParameterKind.IN &&
                    param.getParameterKind() != DBSProcedureParameterKind.INOUT)
                {
                    continue;
                }
                if (hasParam) paramsSignature.append(',');
                hasParam = true;
                if (showParamNames) {
                    paramsSignature.append(param.getName()).append(' ');
                }
                paramsSignature.append(param.getFullTypeName());
            }
            return paramsSignature.toString();
        } else {
            return "";
        }
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.source = null;
        return this;
    }
}
