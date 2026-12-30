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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPHiddenObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/**
 * OracleTableConstraint
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 서버가 고유를 보장하지 않는 키를 알림({@link #canMatchSeveralRows}). 꺼졌거나, 있던 행을 검사하지 않았거나
 *   (NOVALIDATE), 커밋 때 검사할 수 있는(DEFERRABLE) 키는 같은 값의 행이 여럿일 수 있다 (작업 828, docs/chromite/swing-grid-editing.md
 *   "키가 한 행을 가리키지 않을 때")
 * - 2026-12-29 Chromite: CHECK의 상태를 선언의 글로 줌({@link #getCheckState}): Schema Compare가 꺼진 CHECK를 켜진 것으로 만들지 않게 함
 *   (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-30 Chromite: 중첩 테이블의 열에 Oracle이 만든 고유 키를 숨김({@link #isHidden}) (작업 1066,
 *   docs/chromite/schema-compare.md "Oracle의 중첩 테이블")
 */
public class OracleTableConstraint extends OracleTableConstraintBase implements DBPHiddenObject {

    private static final Log log = Log.getLog(OracleTableConstraint.class);

    private String searchCondition;
    // The server holds the constraint for every row at any time: enabled, validated and not deferrable. A new one is made so
    private boolean held = true;
    @Nullable
    private String checkState;

    public OracleTableConstraint(OracleTableBase oracleTable, String name, DBSEntityConstraintType constraintType, String searchCondition, OracleObjectStatus status)
    {
        super(oracleTable, name, constraintType, status, false);
        this.searchCondition = searchCondition;
    }

    public OracleTableConstraint(OracleTableBase table, ResultSet dbResult)
    {
        super(
            table,
            JDBCUtils.safeGetString(dbResult, OracleConstants.COL_CONSTRAINT_NAME),
            getConstraintType(JDBCUtils.safeGetString(dbResult, OracleConstants.COL_CONSTRAINT_TYPE)),
            CommonUtils.notNull(
                CommonUtils.valueOf(OracleObjectStatus.class, JDBCUtils.safeGetStringTrimmed(dbResult, OracleConstants.COLUMN_STATUS)),
                OracleObjectStatus.ENABLED),
            true);
        this.searchCondition = JDBCUtils.safeGetString(dbResult, "SEARCH_CONDITION");
        this.held = getStatus() == OracleObjectStatus.ENABLED
            && "VALIDATED".equals(JDBCUtils.safeGetStringTrimmed(dbResult, "VALIDATED"))
            && "NOT DEFERRABLE".equals(JDBCUtils.safeGetStringTrimmed(dbResult, "DEFERRABLE"));
        if (getConstraintType() == DBSEntityConstraintType.CHECK) {
            this.checkState = readCheckState(dbResult);
        }
    }

    /**
     * What follows the condition of a CHECK in its declaration, empty for a constraint that is enabled, validated and not
     * deferrable. Null when the server doesn't say it.
     */
    @Nullable
    @Property(hidden = true)
    public String getCheckState() {
        return checkState;
    }

    @Nullable
    private static String readCheckState(@NotNull ResultSet dbResult) {
        String status = JDBCUtils.safeGetStringTrimmed(dbResult, OracleConstants.COLUMN_STATUS);
        String validated = JDBCUtils.safeGetStringTrimmed(dbResult, "VALIDATED");
        String deferrable = JDBCUtils.safeGetStringTrimmed(dbResult, "DEFERRABLE");
        if (status == null || validated == null || deferrable == null) {
            return null;
        }
        boolean enabled = "ENABLED".equals(status);
        boolean valid = "VALIDATED".equals(validated);
        List<String> clauses = new ArrayList<>();
        if ("DEFERRABLE".equals(deferrable)) {
            clauses.add("DEFERRED".equals(JDBCUtils.safeGetStringTrimmed(dbResult, "DEFERRED")) ? "DEFERRABLE INITIALLY DEFERRED" : "DEFERRABLE");
        }
        if ("RELY".equals(JDBCUtils.safeGetStringTrimmed(dbResult, "RELY"))) {
            clauses.add("RELY");
        }
        if (!enabled || !valid) {
            clauses.add((enabled ? "ENABLE" : "DISABLE") + (valid ? " VALIDATE" : " NOVALIDATE"));
        }
        return String.join(" ", clauses);
    }

    @Property(viewable = true, editable = true, order = 4)
    public String getSearchCondition()
    {
        return searchCondition;
    }

    public void setSearchCondition(String searchCondition) {
        this.searchCondition = searchCondition;
    }

    /**
     * The unique key that Oracle makes for a nested table column is on a column that Oracle made too, hidden and with a name that no
     * statement can use. A column that the user made invisible is an ordinary one.
     */
    @Override
    public boolean isHidden() {
        return isPersisted() && getConstraintType() == DBSEntityConstraintType.UNIQUE_KEY && getAttributeReferences(null).stream()
            .map(OracleTableConstraintColumn::getAttribute)
            .anyMatch(column -> column.isHidden() && !column.isInvisible());
    }

    @Override
    public boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) {
        return !held;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getContainer(),
            getTable(),
            this);
    }

    public static DBSEntityConstraintType getConstraintType(String code)
    {
        switch (code) {
            case "C":
                return DBSEntityConstraintType.CHECK;
            case "P":
                return DBSEntityConstraintType.PRIMARY_KEY;
            case "U":
                return DBSEntityConstraintType.UNIQUE_KEY;
            case "R":
                return DBSEntityConstraintType.FOREIGN_KEY;
            case "V":
                return OracleConstants.CONSTRAINT_WITH_CHECK_OPTION;
            case "O":
                return OracleConstants.CONSTRAINT_WITH_READ_ONLY;
            case "H":
                return OracleConstants.CONSTRAINT_HASH_EXPRESSION;
            case "F":
                return OracleConstants.CONSTRAINT_REF_COLUMN;
            case "S":
                return OracleConstants.CONSTRAINT_SUPPLEMENTAL_LOGGING;
            default:
                log.debug("Unsupported Oracle constraint type: " + code);
                return DBSEntityConstraintType.CHECK;
        }
    }
}
