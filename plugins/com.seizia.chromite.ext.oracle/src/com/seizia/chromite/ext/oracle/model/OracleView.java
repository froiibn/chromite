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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.oracle.model.source.OracleSourceObject;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.LazyProperty;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyGroup;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSView;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Map;

/**
 * OracleView
 *
 * 설계(Chromite): DDL 글({@link #getObjectDefinitionText})은 {@code DBMS_METADATA}로 읽는다. 그것이 거절하면(다른 스키마의 뷰,
 * {@code SELECT_CATALOG_ROLE} 없음) {@code ALL_VIEWS}의 글로 {@code CREATE OR REPLACE VIEW}를 만든다. 둘 다 글을 주지 않으면 설명 주석을
 * 정의로 돌려주지 않고 {@code DBMS_METADATA}의 오류(오류 없이 글이 없었으면 "definition not found" 오류)를 올린다. 지워진 뷰의 DDL 탭·
 * Generate SQL이 오류 없이 주석 한 줄을 뷰의 정의처럼 보였다. {@code ALL_VIEWS}의 글과 추가 정보(형식 글, OID 글, 형식, 상위 뷰)는 읽을 때마다
 * 그 행으로 다시 채우고, 행이 없거나 값이 없으면 비운다: 앞서 읽은 값이 지워지거나 다시 만든 뷰의 것으로 남지 않게.
 *
 * 변경 이력:
 * - 2026-12-20 정의를 읽지 못하면 {@code -- Oracle view definition is not available} 대신 오류 (결함 537,
 *   docs/chromite/table-ddl-read-errors.md "Oracle 개체의 정의")
 * - 2026-12-20 {@code ALL_VIEWS}에 행이 없으면 대체 글을 비움. 그 글을 한 번 읽은 계정은 뷰가 지워진 뒤에도 새로 고칠 때까지 그 글을 보았다
 *   (결함 544, docs/chromite/table-ddl-read-errors.md "Oracle 원본과 의존 DDL")
 * - 2026-12-20 {@code ALL_VIEWS}에 행이 없으면 추가 정보도 비우고, {@code SUPERVIEW_NAME}이 비면 상위 뷰를 비움. 지워진 뷰와 {@code UNDER} 없이
 *   다시 만든 뷰의 속성 탭이 앞서 읽은 형식·상위 뷰를 보였다 (결함 546, docs/chromite/table-ddl-read-errors.md "새로 읽기")
 */
public class OracleView extends OracleTableBase implements OracleSourceObject, DBSView {
    private static final Log log = Log.getLog(OracleView.class);

    public class AdditionalInfo extends TableAdditionalInfo {
        private String typeText;
        private String oidText;
        private String typeOwner;
        private String typeName;
        private OracleView superView;

        @Property(viewable = false, order = 10, supportsPreview = true)
        public Object getType(DBRProgressMonitor monitor) {
            if (typeOwner == null) {
                return null;
            }

            return OracleDataType.resolveDataType(monitor, getDataSource(), typeOwner, typeName.toString());
        }

        @Property(viewable = false, order = 11)
        public String getTypeText() {
            return typeText;
        }

        public void setTypeText(String typeText) {
            this.typeText = typeText;
        }

        @Property(viewable = false, order = 12)
        public String getOidText() {
            return oidText;
        }

        public void setOidText(String oidText) {
            this.oidText = oidText;
        }

        @Property(viewable = false, editable = true, order = 5)
        public OracleView getSuperView() {
            return superView;
        }

        public void setSuperView(OracleView superView) {
            this.superView = superView;
        }
    }

    private final AdditionalInfo additionalInfo = new AdditionalInfo();
    protected String viewText;
    // Generated from ALL_VIEWS
    private String viewSourceText;
    private OracleDDLFormat currentDDLFormat;

    public OracleView(OracleSchema schema, String name) {
        super(schema, name, false);
    }

    public OracleView(
        OracleSchema schema,
        ResultSet dbResult
    ) {
        super(schema, dbResult);
    }

    @NotNull
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    @Override
    public String getName() {
        return super.getName();
    }

    @Override
    public boolean isView() {
        return true;
    }

    @Override
    public OracleSourceType getSourceType() {
        return OracleSourceType.VIEW;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (viewText == null) {
            currentDDLFormat = OracleDDLFormat.getCurrentFormat(getDataSource());
        }
        OracleDDLFormat newFormat = OracleDDLFormat.FULL;
        boolean isFormatInOptions = !CommonUtils.isEmpty(options) && options.containsKey(OracleConstants.PREF_KEY_DDL_FORMAT);
        if (isFormatInOptions) {
            newFormat = (OracleDDLFormat) options.get(OracleConstants.PREF_KEY_DDL_FORMAT);
        }

        DBException readError = null;
        if (viewText == null || (currentDDLFormat != newFormat && isPersisted())) {
            try {
                if (viewText == null || !isFormatInOptions) {
                    viewText = OracleUtils.getDDL(monitor, getTableTypeName(), this, currentDDLFormat, options);
                } else {
                    viewText = OracleUtils.getDDL(monitor, getTableTypeName(), this, newFormat, options);
                    currentDDLFormat = newFormat;
                }
            } catch (DBException e) {
                // The text of ALL_VIEWS stands in below: DBMS_METADATA refuses another schema's view to an account
                // without SELECT_CATALOG_ROLE (ORA-31603)
                readError = e;
                log.warn("Error getting view definition from system package", e);
            }
        }
        if (CommonUtils.isEmpty(viewText)) {
            loadAdditionalInfo(monitor);
            if (CommonUtils.isEmpty(viewSourceText)) {
                if (readError != null) {
                    throw readError;
                }
                throw new DBException("View " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
            }
            return viewSourceText;
        }
        return viewText;
    }

    public void setObjectDefinitionText(String source) {
        this.viewText = source;
    }

    @Nullable
    @Override
    public AdditionalInfo getAdditionalInfo() {
        return additionalInfo;
    }

    @Override
    protected String getTableTypeName() {
        return "VIEW";
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = AdditionalInfoValidator.class)
    public AdditionalInfo getAdditionalInfo(DBRProgressMonitor monitor) throws DBException {
        synchronized (additionalInfo) {
            if (!additionalInfo.loaded && monitor != null) {
                loadAdditionalInfo(monitor);
            }
            return additionalInfo;
        }
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) throws DBCException {
        this.valid = OracleUtils.getObjectStatus(monitor, this, OracleObjectType.VIEW);
    }

    public void setViewText(String viewText) {
        this.viewText = viewText;
    }

    private void loadAdditionalInfo(DBRProgressMonitor monitor) throws DBException {
        if (!isPersisted()) {
            additionalInfo.loaded = true;
            return;
        }
        String viewDefinitionText = null; // It is truncated definition text
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            boolean isOracle9 = getDataSource().isAtLeastV9();
            try (
                JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT TEXT,TYPE_TEXT,OID_TEXT,VIEW_TYPE_OWNER,VIEW_TYPE" + (isOracle9 ? ",SUPERVIEW_NAME" : "") + "\n" +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(monitor, getDataSource(), "VIEWS") + " WHERE OWNER=? AND VIEW_NAME=?")
            ) {
                dbStat.setString(1, getContainer().getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        viewDefinitionText = JDBCUtils.safeGetString(dbResult, "TEXT");
                        additionalInfo.setTypeText(JDBCUtils.safeGetStringTrimmed(dbResult, "TYPE_TEXT"));
                        additionalInfo.setOidText(JDBCUtils.safeGetStringTrimmed(dbResult, "OID_TEXT"));
                        additionalInfo.typeOwner = JDBCUtils.safeGetStringTrimmed(dbResult, "VIEW_TYPE_OWNER");
                        additionalInfo.typeName = JDBCUtils.safeGetStringTrimmed(dbResult, "VIEW_TYPE");
                        if (isOracle9) {
                            // No super view now (the view was re-created without UNDER): the one of an earlier read is not the view's
                            String superViewName = JDBCUtils.safeGetString(dbResult, "SUPERVIEW_NAME");
                            additionalInfo.setSuperView(
                                CommonUtils.isEmpty(superViewName) ? null : getContainer().getView(monitor, superViewName));
                        }
                    } else {
                        // No row (the view was dropped since the list was read): the values of an earlier read are not the view's
                        additionalInfo.setTypeText(null);
                        additionalInfo.setOidText(null);
                        additionalInfo.typeOwner = null;
                        additionalInfo.typeName = null;
                        additionalInfo.setSuperView(null);
                        log.warn("Cannot find view '" + getFullyQualifiedName(DBPEvaluationContext.UI) + "' metadata");
                    }
                    additionalInfo.loaded = true;
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }

        if (viewDefinitionText != null) {
            StringBuilder paramsList = new StringBuilder();
            Collection<OracleTableColumn> attributes = getAttributes(monitor);
            if (attributes != null) {
                paramsList.append("\n(");
                boolean first = true;
                for (OracleTableColumn column : attributes) {
                    if (!first) {
                        paramsList.append(",");
                    }
                    paramsList.append(DBUtils.getQuotedIdentifier(column));
                    first = false;
                }
                paramsList.append(")");
            }
            viewSourceText = "CREATE OR REPLACE VIEW " + getFullyQualifiedName(DBPEvaluationContext.DDL) + paramsList + "\nAS\n"
                             + viewDefinitionText;
        } else {
            // No text (no row: the view was dropped since the list was read): the text of an earlier read is not the view's
            viewSourceText = null;
        }
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.additionalInfo.loaded = false;
        this.viewText = null;
        this.viewSourceText = null;
        return super.refreshObject(monitor);
    }

    @Override
    public DBEPersistAction[] getCompileActions(DBRProgressMonitor monitor) {
        return new DBEPersistAction[] {
            new OracleObjectPersistAction(
                OracleObjectType.VIEW,
                "Compile view",
                "ALTER VIEW " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " COMPILE"
            )
        };
    }
}
