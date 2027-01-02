/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPScriptObjectExt2;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyCacheValidator;
import com.seizia.chromite.model.meta.LazyProperty;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyGroup;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.format.SQLFormatUtils;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSView;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MySQLView
 *
 * 설계: 정의 글의 질의는 서버가 저장한 질의({@code information_schema.VIEWS.VIEW_DEFINITION})이고, 뷰 이름은 DB 이름을 붙여 쓴다.
 * {@code SHOW CREATE VIEW}는 저장된 질의를 세션의 현재 DB에 맞춰 다시 써서, MySQL은 현재 DB의 이름을 모두 빼고(다른 DB의 뷰라도),
 * MariaDB는 현재 DB가 뷰의 DB이면 그 DB의 이름과 뷰 이름의 DB를 뺀다. 메타 세션의 현재 DB는 연결의 기본 DB라, 그 글을 다른 DB의 쿼리 창에서
 * 실행하면 이름이 그 DB에서 찾아져 실패하거나 다른 DB에 만들어졌다. 저장된 질의는 읽는 표·뷰를 모두 {@code `DB`.`이름`}으로 쓴다(MySQL은 열도).
 * 알고리즘, 정의자와 보안 방식({@code DEFINER}, {@code SQL SECURITY}), 확인 옵션({@code WITH … CHECK OPTION})은 저장된 질의에 없어 {@code SHOW CREATE VIEW}의 글에서 읽는다. 저장된 질의가 비면
 * (읽을 권한 없음) 전처럼 {@code SHOW CREATE VIEW}의 글을 쓴다.
 * 정의를 읽지 못하면(오류, 행 없음) 읽기를 마친 표시를 하지 않고 오류를 올려, 다음 읽기가 서버에서 다시 읽는다. DDL 생성기와 Modify가 새로 읽기
 * ({@link DBPScriptObject#OPTION_REFRESH})를 청하면 서버에서 다시 읽는다({@link MySQLTrigger}와 같음).
 * 확인 옵션 속성({@link CheckOption})의 상수 이름은 {@code information_schema.VIEWS.CHECK_OPTION}의 값과 같아 그 값을 그대로 읽는다. 값이 없거나
 * 모르는 값이면 모르는 확인 옵션(null)이다.
 * 정의 글은 서버의 확인 옵션 절을 담고, 관리자({@code MySQLViewManager})는 속성과 다를 때만 그 절을 바꾼다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 정의의 질의를 저장된 질의로, 뷰 이름에 DB를 붙임. 행이 없으면 빈 정의를 읽은 것으로 두지 않고 오류. 새로 읽기 옵션이면
 *   서버에서 다시 읽음(결함 538, docs/chromite/table-ddl-read-errors.md "MySQL·MariaDB 뷰의 이름", "새로 읽기")
 * - 2026-12-20 Chromite: 확인 옵션 상수 {@code CASCADE}를 서버 값과 같은 {@code CASCADED}로. {@code valueOf("CASCADED")}가 실패해 CASCADED 뷰의
 *   속성이 비었다. 확인 옵션 절의 패턴을 관리자와 함께 씀(결함 543, 같은 문서 "MySQL·MariaDB 뷰의 확인 옵션")
 * - 2026-12-20 Chromite: {@code CHECK_OPTION}이 NULL이면 {@code valueOf(null)}의 NullPointerException이 읽기를 깨뜨렸다. NULL과 모르는 값은
 *   모르는 확인 옵션(null)으로 읽고 앞의 값을 남기지 않음(결함 545, 같은 문서 "MySQL·MariaDB 뷰의 확인 옵션")
 * - 2027-01-02 Chromite: 정의 글이 {@code DEFINER}와 {@code SQL SECURITY}를 담음. 빠져 있어서 뷰를 저장하면 서버가 접속한 계정과
 *   {@code SQL SECURITY DEFINER}로 바꿨다(작업 1452, 같은 문서 "MySQL·MariaDB 뷰의 정의자와 보안 방식")
 * - 2027-01-02 Chromite: {@link #supportsObjectDefinitionOption}: 스키마 비교가 바뀐 뷰를 지우지 않고 그 자리에서 바꿈. 정의자를 쓸 권한이 없어
 *   만들기가 실패하면 뷰가 사라졌을 것이다(작업 1452, docs/chromite/schema-compare.md "뷰 바꾸기")
 */
public class MySQLView extends MySQLTableBase implements DBSView, DBPScriptObjectExt2
{
    private static final Log log = Log.getLog(MySQLView.class);

    /**
     * The check option clause at the end of a view's text (SHOW CREATE VIEW's text and the definition made from it; the
     * stored query, VIEWS.VIEW_DEFINITION, has none). Group 1 is the option as the server writes it (CASCADED or LOCAL).
     */
    public static final Pattern CHECK_OPTION = Pattern.compile("\\s+WITH\\s+(CASCADED|LOCAL)\\s+CHECK\\s+OPTION\\s*$", Pattern.CASE_INSENSITIVE);

    /**
     * SHOW CREATE VIEW's text before the view's name. Quoted names are passed over whole: a definer may be named {@code `a VIEW `}.
     */
    private static final Pattern VIEW_HEAD = Pattern.compile("^((?:[^`]|`[^`]*`)*?) VIEW `");

    /**
     * The definer and security clauses at the end of that head, as the server writes them. Without them the server gives a
     * replaced view the connected account as its definer and SQL SECURITY DEFINER.
     */
    private static final Pattern SECURITY_CLAUSES = Pattern.compile("\\b(?:DEFINER\\s*=|SQL\\s+SECURITY\\s).*$", Pattern.DOTALL);

    /**
     * The view's check option. The constant names are the values of {@code information_schema.VIEWS.CHECK_OPTION}
     * (NONE, CASCADED, LOCAL), which are read with {@link #valueOf}.
     */
    public enum CheckOption {
        NONE(null),
        CASCADED("CASCADED"),
        LOCAL("LOCAL");
        private final String definitionName;

        CheckOption(String definitionName)
        {
            this.definitionName = definitionName;
        }

        public String getDefinitionName()
        {
            return definitionName;
        }
    }

    public static class AdditionalInfo {
        private volatile boolean loaded = false;
        private String definition;
        private CheckOption checkOption;
        private boolean updatable;
        private String definer;
        public String algorithm;

        public boolean isLoaded() { return loaded; }

        //@Property(hidden = true, editable = true, updatable = true, order = -1)
        public String getDefinition() { return definition; }
        public void setDefinition(String definition) { this.definition = definition; }

        @Property(viewable = true, editable = true, updatable = true, order = 4) public CheckOption getCheckOption() { return checkOption; }
        public void setCheckOption(CheckOption checkOption) { this.checkOption = checkOption; }

        @Property(viewable = true, order = 5) public boolean isUpdatable() { return updatable; }
        public void setUpdatable(boolean updatable) { this.updatable = updatable; }
        @Property(viewable = true, order = 6) public String getDefiner() { return definer; }
        public void setDefiner(String definer) { this.definer = definer; }

        @Property(viewable = true, order = 7) public String getAlgorithm() { return algorithm; }
        public void setAlgorithm(String algorithm) { this.algorithm = algorithm; }
    }

    public static class AdditionalInfoValidator implements IPropertyCacheValidator<MySQLView> {
        @Override
        public boolean isPropertyCached(@NotNull MySQLView object, @NotNull Object propertyId)
        {
            return object.additionalInfo.loaded;
        }
    }

    private final AdditionalInfo additionalInfo = new AdditionalInfo();

    public MySQLView(MySQLCatalog catalog)
    {
        super(catalog);
    }

    public MySQLView(
        MySQLCatalog catalog,
        ResultSet dbResult)
    {
        super(catalog, dbResult);
    }

    @NotNull
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    @Override
    public String getName()
    {
        return super.getName();
    }

    @Override
    public boolean isView()
    {
        return true;
    }

    public AdditionalInfo getAdditionalInfo()
    {
        return additionalInfo;
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = AdditionalInfoValidator.class)
    public AdditionalInfo getAdditionalInfo(DBRProgressMonitor monitor) throws DBCException
    {
        synchronized (additionalInfo) {
            if (!additionalInfo.loaded) {
                loadAdditionalInfo(monitor);
            }
            return additionalInfo;
        }
    }

    @Override
    public List<? extends DBSTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    @Nullable
    @Override
    public List<? extends DBSTableConstraint> getConstraints(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    @Override
    public List<? extends DBSTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    @Override
    public List<? extends DBSTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return null;
    }


    private void loadAdditionalInfo(DBRProgressMonitor monitor) throws DBCException
    {
        if (!isPersisted() || getContainer().isSystem()) {
            additionalInfo.loaded = true;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            // The query as the server stores it: every table and view it reads with its database (see the class comment)
            String storedQuery = null;
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + MySQLConstants.COL_CHECK_OPTION + "," + MySQLConstants.COL_DEFINER + "," + MySQLConstants.COL_IS_UPDATABLE +
                    "," + MySQLConstants.COL_VIEW_DEFINITION +
                    " FROM " + MySQLConstants.META_TABLE_VIEWS + " WHERE " + MySQLConstants.COL_TABLE_SCHEMA + "=? AND " + MySQLConstants.COL_TABLE_NAME + "=?")) {
                dbStat.setString(1, getContainer().getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        additionalInfo.setCheckOption(readCheckOption(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_CHECK_OPTION)));
                        additionalInfo.setDefiner(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_DEFINER));
                        additionalInfo.setUpdatable("YES".equals(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_IS_UPDATABLE)));
                        storedQuery = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_VIEW_DEFINITION);
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SHOW CREATE VIEW " + getFullyQualifiedName(DBPEvaluationContext.DDL))) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        String definition = JDBCUtils.safeGetString(dbResult, "Create View");
                        if (definition != null) {
                            Matcher viewHead = VIEW_HEAD.matcher(definition);
                            if (viewHead.find()) {
                                String head = viewHead.group(1);
                                additionalInfo.algorithm = parseAlgorithm(head);
                                String params = "";
                                if (!CommonUtils.isEmpty(additionalInfo.algorithm)) {
                                    params += " ALGORITHM=" + additionalInfo.algorithm + " ";
                                }
                                Matcher securityClauses = SECURITY_CLAUSES.matcher(head);
                                if (securityClauses.find()) {
                                    params += securityClauses.group();
                                }
                                String statement;
                                if (getDataSource().supportsAlterView()) {
                                    statement = isPersisted() ? "ALTER" : "CREATE";
                                } else {
                                    statement = "CREATE OR REPLACE";
                                }
                                String view = definition.substring(head.length());
                                if (!CommonUtils.isEmpty(storedQuery)) {
                                    Matcher checkOption = CHECK_OPTION.matcher(view);
                                    view = " VIEW " + quoteName(getContainer().getName()) + "." + quoteName(getName()) + " AS " + storedQuery
                                        + (checkOption.find() ? checkOption.group() : "");
                                }
                                definition = statement + " " + params + view;
                            }
                        }
                        additionalInfo.setDefinition(
                            SQLFormatUtils.formatSQL(getDataSource(), definition));

                    } else {
                        // No row: the view is gone. Not marked as read, so that the next read asks the server again
                        throw new DBCException("View " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
            additionalInfo.loaded = true;
        }
    }

    /**
     * The check option of a {@code VIEWS.CHECK_OPTION} value; null (unknown) for no value or a value that is no
     * {@link CheckOption}. Unknown leaves the definition's own clause as it is ({@code MySQLViewManager}), and replaces
     * the value read before, so that a refresh never keeps an old one.
     */
    @Nullable
    private static CheckOption readCheckOption(@Nullable String value) {
        if (value == null) {
            return null;
        }
        try {
            return CheckOption.valueOf(value);
        } catch (IllegalArgumentException e) {
            log.warn(e);
            return null;
        }
    }

    private String parseAlgorithm(String ddl) {
        Matcher matcher = Pattern.compile("ALGORITHM\\s*=\\s*([A-Z_]+) ").matcher(ddl);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * A name in backquotes, as the server writes names in the view's text.
     */
    @NotNull
    private static String quoteName(@NotNull String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    /**
     * {@link DBPScriptObject#OPTION_OBJECT_ALTER}: the definition of a saved view replaces the view in place as it is.
     */
    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_OBJECT_ALTER.equals(option);
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException
    {
        // A refresh (the DDL generator and Modify ask for one) reads the server's current definition: another session may
        // have changed or dropped the view since it was read
        if (isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            synchronized (additionalInfo) {
                additionalInfo.loaded = false;
            }
        }
        String definition = getAdditionalInfo(monitor).getDefinition();
        if (definition == null && !isPersisted()) {
            return "";
        }
        return definition;
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException
    {
        getAdditionalInfo().setDefinition(sourceText);
    }

}
