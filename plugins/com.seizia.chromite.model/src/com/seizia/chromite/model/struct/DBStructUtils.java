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
package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeBindingMeta;
import com.seizia.chromite.model.edit.DBEObjectWithDependencies;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.DBERegistry;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.impl.SimpleTypedObject;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.SubTaskProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDataTypeConverter;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.rdb.*;
import com.seizia.chromite.model.virtual.DBVUtils;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Types;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * DBUtils
 *
 * 설계: {@link #mapTargetDataType} picks a target column type for data transfer (Copy Tables, import into a new table).
 * Dialects convert well-known foreign type names first ({@link SQLDataTypeConverter}); the generic part then looks the
 * source type name up in the target. Integer and floating point types fall back to the source JDBC type and its value
 * range instead of parts of the type name, because vendor names (PostgreSQL int4, Oracle BINARY_DOUBLE) are unknown to
 * other databases and the same name can mean a narrower type elsewhere (MySQL FLOAT is single precision).
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: numeric fallback by JDBC type and value range (PostgreSQL int4 became MySQL TINYINT,
 *   float8 became FLOAT, MySQL DOUBLE became SQL Server int, Oracle NUMBER(12,2) became float and NUMBER became int),
 *   shared timestamp checks for dialect converters.
 * - 2026-11-07 Chromite: a decimal without precision (PostgreSQL numeric) no longer takes the target type of the same
 *   name, which has a fixed default precision and scale (SQL Server numeric(18,0), MySQL DECIMAL(10,0)).
 * - 2026-11-25 Chromite: {@link #getObjectNameComment} is public, so a model whose server keeps the comments sent before
 *   CREATE as the object's source (Altibase family) can recognize this line in that source (docs/chromite/altibase.md
 *   "뷰 DDL의 경고 줄").
 * - 2026-11-25 Chromite: a view's script shows the object name line once ({@link #withoutObjectNameComment}). The check
 *   "definition already starts with the line" compared the platform's line ends with the stored definition's, so on
 *   SQL Server and Altibase 7.3 the line was shown once more after every run of the DDL text
 *   (docs/chromite/swing-explorer-object-actions.md "DDL 글의 객체 이름 줄").
 * - 2026-12-19 Chromite: {@link #addDDLLine} writes no delimiter after a DDL that ends with a comment line (a part that could
 *   not be read); the ";" landed inside the comment (defect 511, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: {@link #addDDLLine} ends the DDL as {@link SQLUtils#getStatementEnd} decides, in the table's dialect.
 *   The check of the last line missed a comment after code on the same line ("-- note;") and left a statement followed by a
 *   comment line without its delimiter (a SQL Server view kept with a trailing comment) (defect 517,
 *   docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: {@link #generateTableListDDL} writes the attached objects of the tables and views (PostgreSQL triggers,
 *   rules, policies) after all of them; a rule, trigger or policy that named a table or view written later made the script fail
 *   (defect 529, docs/chromite/table-list-ddl.md).
 * - 2026-12-20 Chromite: {@link #generateTableListDDL} writes each view after the views of the list it reads, as the view's
 *   manager names a view's dependents ({@link DBEObjectWithDependencies}); the views came in the given order and a view
 *   written before the view it reads made the script fail (defect 531, docs/chromite/table-list-ddl.md).
 * - 2026-12-20 Chromite: {@link #generateTableListDDL} writes no object name line before a view when the dialect says the server
 *   keeps the comments before CREATE as the view's source ({@link SQLDialect#isCommentBeforeCreateStored}: SQL Server, the
 *   Altibase family). Running the script stored the line in the view; copies stored by earlier builds are still left out
 *   (task 586, docs/chromite/swing-explorer-object-actions.md "DDL 글의 객체 이름 줄").
 * - 2026-12-20 Chromite: {@link #generateTableListDDL} puts the dialect's batch delimiter line (SQL Server {@code GO}) between
 *   its objects ({@link #addBatchDelimiter}). The objects of several tables and views were one batch, and on SQL Server the
 *   first view failed with 111 ("'CREATE VIEW' must be the first statement in a query batch") (task 590,
 *   docs/chromite/table-list-ddl.md "배치 구분자").
 * - 2026-12-20 Chromite: {@link #addBatchDelimiter} is public for the DDL of other selections (Generate SQL's generator), and
 *   {@link #addDDLLine} writes no statement delimiter in a dialect with batch delimiters: each object is a batch of its own,
 *   and the delimiter after a module's body (a view without one) was stored in the module (task 590).
 * - 2026-12-27 Chromite: {@link #mapTargetDataType} asks the type provider it has found for the default type, not the target
 *   container. A schema (Schema Compare) is no provider, so the first type of the target's list was taken: MySQL ENUM became
 *   PostgreSQL oidvector, datetime Oracle TIME WITH TZ. The first type of the list is no longer taken at all, PostgreSQL inet
 *   became SQL Server geometry in the data transfer too (task 887, docs/chromite/schema-compare.md "대상에 없는 형식").
 * - 2026-12-28 Chromite: {@link #mapTargetDataType} gives a text without a length (SQL Server varchar(MAX)) the target's text
 *   type instead of varchar(100) or character, which refused longer values (task 1054, docs/chromite/schema-compare.md
 *   "길이 없는 문자 형식").
 * - 2026-12-28 Chromite: {@link #mapTargetDataType} gives a varying text no type that pads it (SQLite CHAR(5), which pads
 *   nothing; VARCHAR(5) in H2 became CHARACTER(5)), and one longer than the target's limit the text type instead of the limit
 *   (task 1060, docs/chromite/sqlite-text-length.md).
 * - 2026-12-28 Chromite: {@link #getForeignTextLength} and {@link #getMoneyModifiers} for the type converters of the dialects: the
 *   types that only the source has became numbers, dates, oid or rounded columns, and the values changed without a message.
 *   An unsigned BIGINT takes the target's bigint, which refuses what it can't hold; the name search found PostgreSQL's int4,
 *   which refused everything over 2147483647 (task 903, docs/chromite/swing-data-transfer.md "원본에만 있는 형식").
 * - 2026-12-28 Chromite: {@link #getForeignTextLength} also for the types that became varchar(100) or a date the target refused
 *   values in: PostgreSQL interval, inet, xid, ranges and geometric types, sql_variant, VECTOR. PostgreSQL oid is a bigint (task
 *   903, docs/chromite/swing-data-transfer.md "대상이 거절하던 형식").
 * - 2026-12-29 Chromite: {@link #mapTargetDataType} asks the dialect for the type of a query result's column whose digits stand
 *   inside the name (task 1150, docs/chromite/swing-data-transfer.md "Oracle 쿼리 결과의 형식").
 * - 2026-12-29 Chromite: {@link #readReferences} asks for the columns the foreign key refers to, not for all of the referenced key
 *   (task 1172, docs/chromite/generic-keys.md "외래 키의 참조 열").
 * - 2026-12-29 Chromite: {@link #mapTargetDataType} maps a column of a domain as one of its base type ({@link #resolveDomain}). The
 *   name of a domain says nothing: numbers became floats, money a BIGINT and dates timestamps (task 903,
 *   docs/chromite/swing-data-transfer.md "도메인과 uuid").
 * - 2026-12-29 Chromite: {@link #copyDigits} is the one place that gives a new column the digits of its source (task 914).
 * - 2026-12-29 Chromite: DECFLOAT is a decimal without precision ({@link #isDecimalWithoutPrecision}): H2 tells its digits with a
 *   scale of 0, so new columns were integers and 12.34 became 12 (task 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2026-12-29 Chromite: a number declared with its scale only becomes a decimal of its digits instead of DOUBLE
 *   ({@link DBSEntityAttribute#getImpliedPrecision}): keys of 17 digits in an Oracle INTEGER were rounded in MySQL, MariaDB and SQL
 *   Server (task 1206, docs/chromite/swing-data-transfer.md "Oracle의 INTEGER").
 * - 2026-12-29 Chromite: a decimal without precision becomes the decimal type the dialect names for it instead of DOUBLE
 *   ({@link SQLDataTypeConverter#getUnlimitedDecimalType}): MySQL, MariaDB and SQL Server kept about 16 digits (task 914,
 *   docs/chromite/swing-data-transfer.md "정밀도 없는 수").
 * - 2026-12-29 Chromite: {@link #isNumberHeld} tells whether a column keeps enough of a number (task 914, the same section).
 * - 2026-12-29 Chromite: {@link #getWriteRefusal} finds the columns whose name SQL takes for another column (task 979,
 *   docs/chromite/generic-keys.md "이름이 따옴표째인 열").
 * - 2026-12-29 Chromite: {@link #isWholeNumberType} for transfers, which refuse a fraction there (task 1251,
 *   docs/chromite/swing-data-transfer.md "정수 열로 옮기는 소수")
 * - 2026-12-29 {@link #findSameColumnNames}: 대상이 한 이름으로 보는 두 열 (작업 1282)
 * - 2026-12-30 Chromite: {@link #getObjectNameComment} stays one line when the name has line breaks (task 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 Chromite: {@link #isNumberKept} for columns that ignore their declared digits (task 1360,
 *   docs/chromite/sqlite-type-mapping.md "SQLite가 담지 못하는 수")
 * - 2027-01-02 Chromite: {@link #copyDigits} gives a number without precision no scale either. Oracle made NUMBER(38,10) of a NUMERIC
 *   of SQLite, whose driver tells a scale of 10 for it (task 1045, docs/chromite/schema-compare.md "서버가 바꿔 저장하는 형식 이름")
 * - 2027-01-02 Chromite: {@link #mapTargetDataType} writes numeric(10,-1) and numeric(3,5) as numeric(11,0) and numeric(5,5) for other
 *   databases (task 1422, docs/chromite/postgresql-negative-scale.md)
 * - 2027-01-02 Chromite: {@link #mapWideDecimal}: a decimal with more digits than the target keeps. The servers refused the new
 *   table, or its column had no digits before the decimal point (task 1407, docs/chromite/swing-data-transfer.md "대상보다 긴 십진수")
 * - 2027-01-02 Chromite: {@link #getNumberingType}: the rule of Schema Compare for identities of decimal types, now for the data
 *   transfer too (task 1435, docs/chromite/swing-data-transfer.md "번호를 옮기지 않는 새 테이블")
 */
public final class DBStructUtils {

    private static final Log log = Log.getLog(DBStructUtils.class);

    // PostgreSQL's money doesn't tell its decimals (0 to 4 in the locales); all its digits together are 19 at most
    private static final String MONEY_MODIFIERS_ANY_SCALE = "(23,4)";
    private static final String TYPE_NAME_OID = "oid";
    private static final int MIN_KEPT_DIGITS = 15;
    // As the drivers of PostgreSQL and H2 write them
    private static final Set<String> NOT_FINITE_NUMBERS = Set.of("nan", "infinity", "-infinity");
    private static final String MYSQL_DIALECT_ID = "mysql"; //$NON-NLS-1$
    private static final String POSTGRESQL_DIALECT_ID = "postgresql"; //$NON-NLS-1$
    private static final String SQL_SERVER_DIALECT_ID = "sqlserver"; //$NON-NLS-1$
    private static final Pattern WHOLE_DECIMAL_PATTERN =
        Pattern.compile("(numeric|decimal)\\s*\\(\\s*\\d+\\s*(,\\s*0\\s*)?\\)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final String TYPE_NAME_BIGINT = "BIGINT"; //$NON-NLS-1$
    // INTERVAL DAY(2) TO SECOND(6) of a table's column, INTERVALDS of a query's
    private static final Pattern ORACLE_INTERVAL_PATTERN = Pattern.compile("INTERVAL(DS|YM|.* TO .*)", Pattern.CASE_INSENSITIVE);

    // Value range ranks of integer and floating point types. A larger rank holds every value of a smaller one
    // within the same group (integers below FLOAT_RANK_BASE, floating point types above it).
    private static final int RANK_NONE = 0;
    private static final int RANK_TINYINT = 1;
    private static final int RANK_SMALLINT = 2;
    private static final int RANK_INTEGER = 3;
    private static final int RANK_BIGINT = 4;
    private static final int FLOAT_RANK_BASE = 10;
    private static final int RANK_REAL = 11;
    private static final int RANK_DOUBLE = 12;
    // Binary digits of an IEEE single precision value: JDBC FLOAT up to this precision is a REAL
    private static final int MAX_REAL_BINARY_PRECISION = 24;
    private static final String UNSIGNED_MODIFIER = "unsigned";

    // Standard and common vendor names. The target type actually used is the one with the smallest rank that still
    // holds the source range; the order breaks ties. Double precision names come first because some drivers report
    // single precision types with a large precision (Oracle BINARY_FLOAT as FLOAT with precision 38).
    private static final String[] INTEGER_TYPE_NAMES = {"tinyint", "smallint", "int2", "integer", "int", "int4", "bigint", "int8"};
    private static final String[] FLOAT_TYPE_NAMES = {"double precision", "double", "float8", "binary_double", "float4", "real", "binary_float", "float"};
    private static final String[] DECIMAL_TYPE_NAMES = {"numeric", "decimal", "number"};
    // MySQL takes no more decimals
    private static final int MAX_COMMON_SCALE = 30;
    // Of Oracle. Its driver tells -127 for a FLOAT, which has no scale
    private static final int MIN_DECIMAL_SCALE = -84;
    private static final String TYPE_NAME_DECFLOAT = "decfloat";

    private static final String INT_DATA_TYPE = "int";
    private static final String INTEGER_DATA_TYPE = "integer";
    private static final String FLOAT_DATA_TYPE = "float";
    private static final String REAL_DATA_TYPE = "real";
    private static final String DOUBLE_DATA_TYPE = "double";
    private static final String TEXT_DATA_TYPE = "text";
    private static final String VARCHAR_DATA_TYPE = "varchar";
    private static final String VARCHAR2_DATA_TYPE = "varchar2";
    private static final int DEFAULT_VARCHAR_LENGTH = 100;
    // Without a length these hold one character, or the server refuses the column
    private static final Set<String> TEXT_TYPES_WITH_LENGTH = Set.of("char", "character", "nchar", VARCHAR_DATA_TYPE, VARCHAR2_DATA_TYPE);
    // These fill a shorter text up with spaces
    private static final Set<String> PADDED_TEXT_TYPES = Set.of("char", "character", "nchar");
    private static final List<String> VARYING_TEXT_TYPES = List.of(VARCHAR_DATA_TYPE, VARCHAR2_DATA_TYPE, "character varying");
    private static final Set<String> OTHER_TEXT_TYPES_WITH_LENGTH = Set.of("nvarchar", "nvarchar2", "bpchar");
    // Where no type is named "text"
    private static final List<String> LONG_TEXT_TYPES = List.of("clob", "character large object", "long varchar", "longvarchar");

    @Nullable
    public static DBSEntityReferrer getEnumerableConstraint(@NotNull DBRProgressMonitor monitor, @NotNull DBDAttributeBinding attribute) throws DBException {
        DBSEntityAttribute entityAttribute = attribute.getEntityAttribute();
        if (entityAttribute != null) {
            return getEnumerableConstraint(monitor, entityAttribute);
        }
        return null;
    }

    @Nullable
    public static DBSEntityReferrer getEnumerableConstraint(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute entityAttribute) throws DBException {
        List<DBSEntityReferrer> refs = DBUtils.getAttributeReferrers(monitor, entityAttribute, true);
        DBSEntityReferrer constraint = refs.isEmpty() ? null : refs.get(0);
        if (constraint != null) {
            DBSEntity associatedEntity = getAssociatedEntity(monitor, constraint);
            if (associatedEntity instanceof DBSDictionary dictionary) {
                if (dictionary.supportsDictionaryEnumeration()) {
                    return constraint;
                }
            }
        }
        return null;
    }

    @Nullable
    public static DBSEntity getAssociatedEntity(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityConstraint constraint
    ) throws DBException {
        if (constraint instanceof DBSEntityAssociationLazy associationLazy) {
            return associationLazy.getAssociatedEntity(monitor);
        } else if (constraint instanceof DBSEntityAssociation association) {
            return association.getAssociatedEntity();
        }
        return null;
    }

    @NotNull
    public static String generateTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @NotNull Map<String, Object> options,
        boolean addComments
    ) throws DBException {
        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();
        final SQLObjectEditor<?, ?> entityEditor = editorsRegistry.getObjectManager(table.getClass(), SQLObjectEditor.class);
        if (entityEditor instanceof SQLTableManager tableManager) {
            DBEPersistAction[] ddlActions = tableManager.getTableDDL(monitor, table, options);
            return SQLUtils.generateScript(table.getDataSource(), ddlActions, addComments);
        }
        log.debug("Table editor not found for " + table.getClass().getName());
        return SQLUtils.generateCommentLine(table.getDataSource(), "Can't generate DDL: table editor not found for " + table.getClass().getName());
    }

    @NotNull
    public static String generateObjectDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject object,
        @NotNull Map<String, Object> options,
        boolean addComments
    ) throws DBException {
        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();
        final SQLObjectEditor entityEditor = editorsRegistry.getObjectManager(object.getClass(), SQLObjectEditor.class);
        if (entityEditor != null) {
            SQLObjectEditor.ObjectCreateCommand createCommand = entityEditor.makeCreateCommand(object, options);
            DBEPersistAction[] ddlActions = createCommand.getPersistActions(monitor, DBUtils.getDefaultContext(object, true), options);

            return SQLUtils.generateScript(object.getDataSource(), ddlActions, addComments);
        }
        log.debug("Object editor not found for " + object.getClass().getName());
        return SQLUtils.generateCommentLine(object.getDataSource(), "Can't generate DDL: object editor not found for " + object.getClass().getName());
    }

    public static String getTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        Map<String, Object> options,
        boolean addComments
    ) throws DBException {
        if (table instanceof DBPScriptObject scriptObject) {
            String definitionText = scriptObject.getObjectDefinitionText(monitor, options);
            if (!CommonUtils.isEmpty(definitionText)) {
                return definitionText;
            }
        }
        return generateTableDDL(monitor, table, options, addComments);
    }

    /**
     * The DDL of several tables and views as one script that runs in this order: the tables in foreign key order, the tables
     * that refer to each other in a cycle (their foreign keys separately where the table can leave them out), the views (each
     * after the views of the list it reads, {@link #getViewsInCreateOrder}), then the objects attached to the tables and views
     * ({@link DBPScriptObject#OPTION_DDL_SKIP_ATTACHED_OBJECTS}). The attached objects (PostgreSQL triggers, rules, policies)
     * may name any table or view of the list, so with more than one object they come after all of them; with one object the
     * DDL is the object's whole DDL, as before. Where the dialect separates batches each object is a batch of its own
     * ({@link #addBatchDelimiter}).
     */
    public static <T extends DBSEntity> void generateTableListDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull StringBuilder sql,
        @NotNull Collection<T> tablesOrViews,
        Map<String, Object> options,
        boolean addComments
    ) throws DBException {
        final int listStart = sql.length();
        List<T> goodTableList = new ArrayList<>();
        List<T> cycleTableList = new ArrayList<>();
        List<T> goodCycleTableList = new ArrayList<>();
        List<T> viewList = new ArrayList<>();

        DBStructUtils.sortTableList(monitor, tablesOrViews, goodTableList, cycleTableList, viewList);

        // The tables and views whose attached objects are written after all tables and views
        Set<T> attachedObjectsLater = new HashSet<>();
        if (tablesOrViews.size() > 1) {
            for (T table : tablesOrViews) {
                if (
                    table instanceof DBPScriptObject &&
                    table instanceof DBPScriptObjectExt2 so2 &&
                    so2.supportsObjectDefinitionOption(DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS) &&
                    so2.supportsObjectDefinitionOption(DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS))
                {
                    attachedObjectsLater.add(table);
                }
            }
        }

        // Good tables: generate full DDL
        for (T table : goodTableList) {
            addBatchDelimiter(sql, listStart, SQLUtils.getDialectFromObject(table));
            sql.append(getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_definition));
            addDDLLine(sql, DBStructUtils.getTableDDL(monitor, table, getDefinitionOptions(table, options, attachedObjectsLater), addComments),
                SQLUtils.getDialectFromObject(table));
        }
        {
            // Cycle tables: generate CREATE TABLE and CREATE FOREIGN KEY separately
            // This doesn't work if table implementation doesn't support DDL restructure
            for (T table : cycleTableList) {
                if (
                    table instanceof DBPScriptObjectExt2 so2 &&
                    so2.supportsObjectDefinitionOption(DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS) &&
                    so2.supportsObjectDefinitionOption(DBPScriptObject.OPTION_DDL_ONLY_FOREIGN_KEYS))
                {
                    goodCycleTableList.add(table);
                }
            }
            cycleTableList.removeAll(goodCycleTableList);

            if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS, true)) {
                for (T table : goodCycleTableList) {
                    addBatchDelimiter(sql, listStart, SQLUtils.getDialectFromObject(table));
                    sql.append(getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_definition));
                    addDDLLine(sql, DBStructUtils.getTableDDL(monitor, table, getDefinitionOptions(table, options, attachedObjectsLater), addComments),
                        SQLUtils.getDialectFromObject(table));
                }
            } else {
                Map<String, Object> optionsNoFK = new HashMap<>(options);
                optionsNoFK.put(DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS, true);
                for (T table : goodCycleTableList) {
                    addBatchDelimiter(sql, listStart, SQLUtils.getDialectFromObject(table));
                    sql.append(getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_definition));
                    addDDLLine(sql, DBStructUtils.getTableDDL(monitor, table, getDefinitionOptions(table, optionsNoFK, attachedObjectsLater), addComments),
                        SQLUtils.getDialectFromObject(table));
                }
                Map<String, Object> optionsOnlyFK = new HashMap<>(options);
                optionsOnlyFK.put(DBPScriptObject.OPTION_DDL_ONLY_FOREIGN_KEYS, true);
                for (T table : goodCycleTableList) {
                    addBatchDelimiter(sql, listStart, SQLUtils.getDialectFromObject(table));
                    sql.append(getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_foreign_keys));
                    addDDLLine(sql, DBStructUtils.getTableDDL(monitor, table, optionsOnlyFK, addComments), SQLUtils.getDialectFromObject(table));
                }
            }

            // the rest - tables which can't split their DDL
            for (T table : cycleTableList) {
                addBatchDelimiter(sql, listStart, SQLUtils.getDialectFromObject(table));
                sql.append(getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_definition));
                addDDLLine(sql, DBStructUtils.getTableDDL(monitor, table, getDefinitionOptions(table, options, attachedObjectsLater), addComments),
                    SQLUtils.getDialectFromObject(table));
            }
        }
        // Views: after all tables, each after the views of the list it reads
        viewList = getViewsInCreateOrder(monitor, viewList);
        for (T table : viewList) {
            String objectNameComment = getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_source);
            String tableDDL = DBStructUtils.getTableDDL(monitor, table, getDefinitionOptions(table, options, attachedObjectsLater), addComments);
            SQLDialect dialect = SQLUtils.getDialectFromObject(table);
            addBatchDelimiter(sql, listStart, dialect);
            // A server that keeps the comments before CREATE would store the line in the view's source when the script runs
            if (!dialect.isCommentBeforeCreateStored()) {
                sql.append(objectNameComment);
            }
            addDDLLine(sql, withoutObjectNameComment(tableDDL, objectNameComment), dialect);
        }
        // Attached objects: once every table and view they may name exists, in the order of their tables and views
        if (!attachedObjectsLater.isEmpty()) {
            Map<String, Object> optionsOnlyAttached = new HashMap<>(options);
            optionsOnlyAttached.put(DBPScriptObject.OPTION_DDL_ONLY_ATTACHED_OBJECTS, true);
            List<T> writtenTables = new ArrayList<>(goodTableList);
            writtenTables.addAll(goodCycleTableList);
            writtenTables.addAll(cycleTableList);
            writtenTables.addAll(viewList);
            for (T table : writtenTables) {
                if (!attachedObjectsLater.contains(table)) {
                    continue;
                }
                // The object's own text: an empty one means it has none (getTableDDL would generate the whole DDL instead)
                String attachedDDL = ((DBPScriptObject) table).getObjectDefinitionText(monitor, optionsOnlyAttached);
                if (!CommonUtils.isEmptyTrimmed(attachedDDL)) {
                    addBatchDelimiter(sql, listStart, SQLUtils.getDialectFromObject(table));
                    sql.append(getObjectNameComment(table, ModelMessages.struct_utils_object_ddl_attached_objects));
                    addDDLLine(sql, attachedDDL, SQLUtils.getDialectFromObject(table));
                }
            }
        }
        monitor.done();
    }

    /**
     * The views of a list in the order their DDL runs: each after the views of the list it reads, as the view's object
     * manager names the objects that depend on a view ({@link DBEObjectWithDependencies}), otherwise in the given order.
     * Depth first: a view that another one reads and that comes later moves up to just before the first view that reads it.
     * Views whose manager names nothing keep the given order, so a driver without such a manager writes them as before. If
     * the dependencies can't be read the given order stays; a cycle is cut where it closes, so each view is written once.
     */
    @NotNull
    private static <T extends DBSEntity> List<T> getViewsInCreateOrder(@NotNull DBRProgressMonitor monitor, @NotNull List<T> views) {
        if (views.size() < 2) {
            return views;
        }
        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();
        // For each view, the views of the list it reads, in the given order
        Map<T, List<T>> viewsRead = new HashMap<>();
        for (T view : views) {
            DBEObjectWithDependencies manager = editorsRegistry.getObjectManager(view.getClass(), DBEObjectWithDependencies.class);
            if (manager == null) {
                continue;
            }
            try {
                for (DBSObject dependent : manager.getDependentObjectsList(monitor, view)) {
                    int index = views.indexOf(dependent);
                    if (index >= 0 && dependent != view) {
                        viewsRead.computeIfAbsent(views.get(index), key -> new ArrayList<>()).add(view);
                    }
                }
            } catch (DBException e) {
                log.warn("Can't read the objects that depend on " + DBUtils.getObjectFullName(view, DBPEvaluationContext.DDL) +
                    ": the views are written in the given order", e);
                return views;
            }
        }
        if (viewsRead.isEmpty()) {
            return views;
        }
        List<T> ordered = new ArrayList<>(views.size());
        Set<T> visited = new HashSet<>();
        for (T view : views) {
            addAfterViewsRead(view, viewsRead, visited, ordered);
        }
        return ordered;
    }

    private static <T> void addAfterViewsRead(@NotNull T view, @NotNull Map<T, List<T>> viewsRead, @NotNull Set<T> visited, @NotNull List<T> ordered) {
        if (!visited.add(view)) {
            return;
        }
        for (T viewRead : viewsRead.getOrDefault(view, Collections.emptyList())) {
            addAfterViewsRead(viewRead, viewsRead, visited, ordered);
        }
        ordered.add(view);
    }

    /**
     * The options of the DDL of a table or view of a list: without its attached objects when the list writes them after all
     * tables and views.
     */
    private static Map<String, Object> getDefinitionOptions(
        @NotNull DBSEntity table,
        Map<String, Object> options,
        @NotNull Set<? extends DBSEntity> attachedObjectsLater
    ) {
        if (!attachedObjectsLater.contains(table)) {
            return options;
        }
        Map<String, Object> definitionOptions = new HashMap<>(options);
        definitionOptions.put(DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS, true);
        return definitionOptions;
    }

    /**
     * The comment line (and empty line) put before an object's DDL in a generated script, e.g. "-- schema.view Source".
     * Empty when the connection's "extra DDL info" option is off or the dialect has no single-line comment.
     */
    @NotNull
    public static String getObjectNameComment(@NotNull DBSObject object, @NotNull String comment) {
        DBPDataSource dataSource = object.getDataSource();
        if (dataSource == null) {
            return "";
        }
        if (!dataSource.getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_EXTRA_DDL_INFO)) {
            // Skip this step, then
            return "";
        }
        String[] singleLineComments = dataSource.getSQLDialect().getSingleLineComments();
        if (ArrayUtils.isEmpty(singleLineComments)) {
            return "";
        }
        String lf = GeneralUtils.getDefaultLineSeparator();
        // One line, as withoutObjectNameComment looks for it: a line break in the name would end the comment
        return singleLineComments[0].trim() + " " +
            CommonUtils.getSingleLineString(DBUtils.getObjectFullName(object, DBPEvaluationContext.DDL)) +
            " " + comment + lf + lf;
    }

    /**
     * The definition without the copies of the object name line ({@link #getObjectNameComment}) at its start, so that the
     * script shows the line at most once. Servers that keep the comments sent before CREATE as the object's source
     * ({@link SQLDialect#isCommentBeforeCreateStored}) get no such line from the script any more, but sources run from
     * the scripts of earlier builds hold one copy or more; there the line is not shown at all. Lines are compared
     * stripped: the line ends with the platform's line separator, a stored definition with the line ends its client sent.
     * Only lines at the start that are the name line exactly count: the same text further down, and every other comment
     * line, are the user's.
     */
    @NotNull
    private static String withoutObjectNameComment(@NotNull String definition, @NotNull String objectNameComment) {
        String objectNameLine = objectNameComment.strip();
        if (objectNameLine.isEmpty()) {
            return definition;
        }
        int rest = -1;
        int start = 0;
        while (start < definition.length()) {
            int lineEnd = definition.indexOf('\n', start);
            int next = lineEnd < 0 ? definition.length() : lineEnd + 1;
            String line = definition.substring(start, next).strip();
            if (line.equals(objectNameLine)) {
                rest = next;
            } else if (!line.isEmpty()) {
                break;
            }
            start = next;
        }
        return rest < 0 ? definition : definition.substring(rest);
    }

    /**
     * {@link #addDDLLine(StringBuilder, String, SQLDialect)} with the comments and quotes of standard SQL.
     */
    public static void addDDLLine(@NotNull StringBuilder sql, @NotNull String ddl) {
        addDDLLine(sql, ddl, BasicSQLDialect.INSTANCE);
    }

    /**
     * Appends the DDL and the statement delimiter after it, if it does not end with one yet, then empty lines. A DDL that
     * ends with comments ends with the delimiter of its last statement, as {@link SQLUtils#getStatementEnd} decides. A
     * dialect with batch delimiters (SQL Server) gets no statement delimiter: each object of a list is a batch of its own
     * ({@link #addBatchDelimiter}), and a module's body runs to the end of its batch, so the server would store the
     * delimiter in a view, routine or trigger.
     *
     * @param dialect the DDL's dialect, for its comments, quotes and batch delimiters
     */
    public static void addDDLLine(@NotNull StringBuilder sql, @NotNull String ddl, @NotNull SQLDialect dialect) {
        ddl = ddl.trim();
        if (!CommonUtils.isEmpty(ddl)) {
            String lf = GeneralUtils.getDefaultLineSeparator();
            sql.append(ddl);
            if (dialect.getBatchDelimiters().length == 0) {
                sql.append(SQLUtils.getStatementEnd(dialect, ddl, SQLConstants.DEFAULT_STATEMENT_DELIMITER, lf));
            }
            sql.append(lf).append(lf).append(lf);
        }
    }

    /**
     * {@link #addBatchDelimiter(StringBuilder, int, SQLDialect, String)} with the platform's line separator, as
     * {@link #addDDLLine} ends its lines.
     */
    private static void addBatchDelimiter(@NotNull StringBuilder sql, int listStart, @NotNull SQLDialect dialect) {
        addBatchDelimiter(sql, listStart, dialect, GeneralUtils.getDefaultLineSeparator());
    }

    /**
     * Ends the batch of what a script of several objects wrote so far with the dialect's batch delimiter line (SQL Server
     * {@code GO}), before the script's next object. {@code CREATE SCHEMA}, {@code VIEW}, {@code PROCEDURE}, {@code FUNCTION}
     * and {@code TRIGGER} must start their batch, and a module's body runs to the end of it, so a script of several objects
     * runs only with each object in a batch of its own, as the schema DDL of such a server is written. The line follows the
     * last statement directly; the empty lines between the objects stay after it. Nothing for a dialect without batch
     * delimiters, so its text is as before, and nothing before the script's first object or after its last one: a single
     * object's text is its DDL tab's, and the callers end the whole text themselves (the schema DDL with its own batch
     * delimiter, the query window with the one it adds after a DDL).
     *
     * @param listStart the length of {@code sql} before the script's first object
     * @param lineSeparator the line separator of the script's text
     */
    public static void addBatchDelimiter(
        @NotNull StringBuilder sql,
        int listStart,
        @NotNull SQLDialect dialect,
        @NotNull String lineSeparator
    ) {
        String[] batchDelimiters = dialect.getBatchDelimiters();
        if (batchDelimiters.length == 0) {
            return;
        }
        int end = sql.length();
        while (end > listStart && Character.isWhitespace(sql.charAt(end - 1))) {
            end--;
        }
        if (end > listStart) {
            sql.insert(end, lineSeparator + batchDelimiters[0]);
        }
    }

    public static <T extends DBSEntity> void sortTableList(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Collection<T> input,
        @NotNull List<T> simpleTables,
        @NotNull List<T> cyclicTables,
        @NotNull List<T> views
    ) throws DBException {
        monitor.beginTask("Sorting table list", input.size());
        List<T> realTables = new ArrayList<>();
        for (T entity : input) {
            if (entity instanceof DBSView || (entity instanceof DBSTable table && table.isView())) {
                views.add(entity);
            } else {
                realTables.add(entity);
            }
        }
        DBRProgressMonitor proxyMonitor = new SubTaskProgressMonitor(monitor);

        // 1. Get tables without FKs
        for (Iterator<T> iterator = realTables.iterator(); iterator.hasNext(); ) {
            if (monitor.isCanceled()) {
                break;
            }
            T table = iterator.next();
            try {
                if (CommonUtils.isEmpty(table.getAssociations(proxyMonitor))) {
                    simpleTables.add(table);
                    iterator.remove();
                }
            } catch (DBException e) {
                log.debug(e);
            }
            monitor.worked(1);
        }

        // 2. Get tables referring tables from p.1 only
        // 3. Repeat p.2 until something is found
        boolean refsFound = true;
        while (refsFound) {
            if (monitor.isCanceled()) {
                break;
            }
            refsFound = false;
            for (Iterator<T> iterator = realTables.iterator(); iterator.hasNext(); ) {
                if (monitor.isCanceled()) {
                    break;
                }
                T table = iterator.next();
                try {
                    boolean allGood = true;
                    for (DBSEntityAssociation ref : CommonUtils.safeCollection(table.getAssociations(proxyMonitor))) {
                        monitor.worked(1);
                        DBSEntity refEntity = ref.getAssociatedEntity();
                        if (refEntity == null || (!simpleTables.contains(refEntity) && refEntity != table)) {
                            allGood = false;
                            break;
                        }
                    }
                    if (allGood) {
                        simpleTables.add(table);
                        iterator.remove();
                        refsFound = true;
                    }
                } catch (DBException e) {
                    log.error(e);
                }
            }
        };

        // 4. The rest is cycled tables
        cyclicTables.addAll(realTables);
        monitor.done();
    }

    /**
     * @return the column with the type its domain is made of. The column itself if its type is no domain, or if the target is of the
     * same product and may have the domain
     */
    @NotNull
    public static DBSEntityAttribute resolveDomain(@NotNull DBSEntityAttribute column, @NotNull DBPDataSource target) {
        DBPDataSource source = column.getDataSource();
        DBSEntityAttribute baseColumn = source == null || source.getClass() == target.getClass() ? null : column.getDomainBaseColumn();
        return baseColumn == null ? column : baseColumn;
    }

    @NotNull
    public static String mapTargetDataType(
        @Nullable DBSObject objectContainer,
        @NotNull DBSTypedObject srcTypedObject,
        boolean addModifiers
    ) {
        boolean isBindingWithEntityAttr = false;
        if (srcTypedObject instanceof DBDAttributeBinding attributeBinding) {
            if (attributeBinding.getEntityAttribute() != null) {
                isBindingWithEntityAttr = true;
            } else if (addModifiers && objectContainer != null && attributeBinding.getMetaAttribute() != null &&
                attributeBinding.getDataSource().getClass() == objectContainer.getDataSource().getClass()
            ) {
                // A column of a query result into the same product, also over another connection
                String nameWithDigits = objectContainer.getDataSource().getSQLDialect()
                    .getTypeNameWithDigits(attributeBinding.getMetaAttribute(), true);
                if (nameWithDigits != null) {
                    return nameWithDigits;
                }
            }
        }
        if (objectContainer != null && (srcTypedObject instanceof DBSEntityAttribute || isBindingWithEntityAttr || (
                srcTypedObject instanceof DBSObject dbsObject &&  objectContainer.getDataSource() == dbsObject.getDataSource()))) {
            // If source and target datasources have the same type then just return the same type name
            DBPDataSource srcDataSource = ((DBSObject) srcTypedObject).getDataSource();
            assert srcDataSource != null;
            DBPDataSource tgtDataSource = objectContainer.getDataSource();
            assert tgtDataSource != null;
            if (srcDataSource.getClass() == tgtDataSource.getClass() && addModifiers) {
                return srcTypedObject.getFullTypeName();
            }
        }
        Integer impliedPrecision = null;
        if (objectContainer != null && objectContainer.getDataSource() != null) {
            DBSEntityAttribute sourceColumn = srcTypedObject instanceof DBDAttributeBinding binding ? binding.getEntityAttribute()
                : srcTypedObject instanceof DBSEntityAttribute attribute ? attribute : null;
            DBSEntityAttribute baseColumn = sourceColumn == null ? null : resolveDomain(sourceColumn, objectContainer.getDataSource());
            if (baseColumn != sourceColumn) {
                srcTypedObject = baseColumn;
            }
            impliedPrecision = baseColumn == null ? null : baseColumn.getImpliedPrecision();
            String decimalType = mapWideDecimal(objectContainer.getDataSource().getSQLDialect(), srcTypedObject);
            if (decimalType != null) {
                return decimalType;
            }
        }

        {
            SQLDataTypeConverter dataTypeConverter = objectContainer == null || objectContainer.getDataSource() == null ? null :
                DBUtils.getAdapter(SQLDataTypeConverter.class, objectContainer.getDataSource().getSQLDialect());
            if (dataTypeConverter != null && srcTypedObject instanceof DBSObject dbsObject) {
                DBPDataSource srcDataSource = dbsObject.getDataSource();
                assert srcDataSource != null;
                DBPDataSource tgtDataSource = objectContainer.getDataSource();
                String targetTypeName = dataTypeConverter.convertExternalDataType(
                    srcDataSource.getSQLDialect(),
                    srcTypedObject, DBUtils.getAdapter(DBPDataTypeProvider.class, tgtDataSource)
                );
                if (targetTypeName != null) {
                    return targetTypeName;
                }
            }
        }

        String typeName = srcTypedObject.getTypeName();
        String typeNameLower = typeName.toLowerCase(Locale.ENGLISH);
        DBPDataKind dataKind = srcTypedObject.getDataKind();

        DBPDataTypeProvider dataTypeProvider = DBUtils.getParentOfType(DBPDataTypeProvider.class, objectContainer);
        if (dataTypeProvider != null) {
            DBSDataType dataType = dataTypeProvider.getLocalDataType(typeName);
            if (dataType == null && typeName.contains("(")) {
                // It seems this data type has modifiers. Try to find without modifiers
                dataType = dataTypeProvider.getLocalDataType(SQLUtils.stripColumnTypeModifiers(typeName));
                if (dataType != null) {
                    int startPos = typeName.indexOf("(");
                    typeName = dataType + typeName.substring(startPos);
                }
            }
            if (dataType == null && typeNameLower.equals(DOUBLE_DATA_TYPE)) {
                dataType = dataTypeProvider.getLocalDataType("DOUBLE PRECISION");
                if (dataType != null) {
                    typeName = dataType.getTypeName();
                }
            }
            if (dataType != null && !DBPDataKind.canConsume(dataKind, dataType.getDataKind())) {
                // Type mismatch
                dataType = null;
            }
            if (impliedPrecision != null) {
                Integer scale = srcTypedObject.getScale();
                DBSDataType decimalType = findDecimalType(dataTypeProvider);
                if (scale != null && scale >= 0 && scale <= MAX_COMMON_SCALE &&
                    decimalType != null && CommonUtils.toInt(decimalType.getPrecision()) >= impliedPrecision
                ) {
                    return decimalType.getTypeName() + "(" + impliedPrecision + "," + scale + ")";
                }
            }
            if (dataKind == DBPDataKind.NUMERIC && isDecimalWithoutPrecision(srcTypedObject)) {
                SQLDataTypeConverter converter = DBUtils.getAdapter(
                    SQLDataTypeConverter.class, objectContainer.getDataSource().getSQLDialect());
                String decimalType = converter == null ? null : converter.getUnlimitedDecimalType();
                if (decimalType != null) {
                    return decimalType;
                }
            }
            if (dataKind == DBPDataKind.NUMERIC) {
                // Choose by the source JDBC type and value range. Guessing by name parts below picked the first
                // target type containing "int" (MySQL TINYINT for PostgreSQL int4/int8) or "float" (single precision
                // FLOAT for float8), and an equal name may be narrower in the target (SQL Server float -> MySQL FLOAT).
                int sourceRank = getNumericRank(srcTypedObject.getTypeID(), srcTypedObject.getPrecision(), srcTypedObject.getFullTypeName(), false);
                if (dataType != null && !isDecimalFloat(dataType) &&
                    (isNarrowerNumericType(dataType, sourceRank) || isDecimalWithoutPrecision(srcTypedObject))
                ) {
                    // A decimal without precision holds any scale; the target type of the same name without
                    // modifiers has a fixed default (SQL Server numeric(18,0), MySQL DECIMAL(10,0)) and cut the values
                    dataType = null;
                }
                if (dataType == null) {
                    DBSDataType rangeType = findNumericTargetType(dataTypeProvider, srcTypedObject, sourceRank);
                    if (rangeType != null) {
                        dataType = rangeType;
                        typeName = rangeType.getTypeName();
                    }
                }
            }
            if (dataType == null) {
                // Type not supported by target database
                // Let's try to find something similar
                Map<String, DBSDataType> possibleTypes = new LinkedHashMap<>();
                for (DBSDataType type : dataTypeProvider.getLocalDataTypes()) {
                    if (DBPDataKind.canConsume(type.getDataKind(), dataKind)) {
                        possibleTypes.put(type.getTypeName().toLowerCase(Locale.ENGLISH), type);
                    }
                }
                DBSDataType targetType = null;
                if (!possibleTypes.isEmpty()) {
                    // Try to get any partial match
                    targetType = possibleTypes.get(typeNameLower);
                    if (targetType == null && dataKind == DBPDataKind.NUMERIC) {
                        // Try to find appropriate type with the same scale/precision
                        for (DBSDataType type : possibleTypes.values()) {
                            if (CommonUtils.equalObjects(type.getScale(), srcTypedObject.getScale()) &&
                                CommonUtils.equalObjects(type.getPrecision(), srcTypedObject.getPrecision()))
                            {
                                targetType = type;
                                break;
                            }
                        }
                        if (targetType == null) {
                            if (typeNameLower.contains(FLOAT_DATA_TYPE) ||
                                typeNameLower.contains(REAL_DATA_TYPE) ||
                                (srcTypedObject.getScale() != null && srcTypedObject.getScale() > 0 && srcTypedObject.getScale() <= 6))
                            {
                                for (String psn : possibleTypes.keySet()) {
                                    if (psn.contains(FLOAT_DATA_TYPE) || psn.contains(REAL_DATA_TYPE)) {
                                        targetType = possibleTypes.get(psn);
                                        break;
                                    }
                                }
                            } else if (typeNameLower.contains(DOUBLE_DATA_TYPE) ||
                                (srcTypedObject.getScale() != null && srcTypedObject.getScale() > 0 && srcTypedObject.getScale() <= 15))
                            {
                                for (String psn : possibleTypes.keySet()) {
                                    if (psn.contains(DOUBLE_DATA_TYPE)) {
                                        targetType = possibleTypes.get(psn);
                                        break;
                                    }
                                }
                            } else if ((INT_DATA_TYPE.equals(typeNameLower) && possibleTypes.get(INTEGER_DATA_TYPE) != null)
                                || (INTEGER_DATA_TYPE.equals(typeNameLower) && possibleTypes.get(INT_DATA_TYPE) != null))
                            {
                                // Let's use the closest int/integer synonym
                                targetType = INT_DATA_TYPE.equals(typeNameLower)
                                    ? possibleTypes.get(INTEGER_DATA_TYPE) : possibleTypes.get(INT_DATA_TYPE);

                            } else if (typeNameLower.contains(INT_DATA_TYPE)) {
                                // Ok, probably we do not have int/integer types, let's find something similar
                                for (String psn : possibleTypes.keySet()) {
                                    if (psn.contains(INT_DATA_TYPE)) {
                                        targetType = possibleTypes.get(psn);
                                        break;
                                    }
                                }
                            }
                        }
                    } else if (targetType == null && dataKind == DBPDataKind.STRING) {
                        if (typeNameLower.contains(TEXT_DATA_TYPE) || srcTypedObject.getMaxLength() <= 0) {
                            // Search data types ending with "text" for the source data type including "text".
                            // Like "longtext", "ntext", "mediumtext".
                            // Other string data types can also be turned into the "text" data type if they have no length.
                            if (possibleTypes.containsKey(TEXT_DATA_TYPE)) {
                                targetType = possibleTypes.get(TEXT_DATA_TYPE);
                            } else {
                                for (Map.Entry<String, DBSDataType> type : possibleTypes.entrySet()) {
                                    if (type.getKey().endsWith(TEXT_DATA_TYPE) && type.getValue().getDataKind() == DBPDataKind.STRING) {
                                        targetType = type.getValue();
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
                if (targetType == null) {
                    // Of the provider: the container can be a schema, which has no default types. The default stays when it
                    // isn't among the types of the source's kind (varchar for PostgreSQL inet): another type of that kind
                    // (geometry) doesn't hold the value.
                    typeName = dataTypeProvider.getDefaultDataTypeName(dataKind);
                    typeNameLower = typeName.toLowerCase(Locale.ENGLISH);
                    if (!possibleTypes.isEmpty()) {
                        targetType = possibleTypes.get(typeNameLower);
                    }
                }
                if (targetType != null) {
                    typeName = targetType.getTypeName();
                }
            }
            if (dataType != null) {
                dataKind = dataType.getDataKind();
                // Datatype caches ignore case, but we probably should use it with the original case
                if (typeName.equalsIgnoreCase(dataType.getTypeName())) {
                    typeName = dataType.getTypeName();
                }
            }
            if (addModifiers && (isTextWithoutLength(srcTypedObject) || isLongerThanTargetTexts(srcTypedObject, objectContainer)) &&
                TEXT_TYPES_WITH_LENGTH.contains(typeName.toLowerCase(Locale.ENGLISH))
            ) {
                DBSDataType textType = findLongTextType(dataTypeProvider);
                if (textType != null) {
                    typeName = textType.getTypeName();
                    typeNameLower = typeName.toLowerCase(Locale.ENGLISH);
                    dataKind = textType.getDataKind();
                }
            }
            if (isVaryingText(srcTypedObject) && PADDED_TEXT_TYPES.contains(typeName.toLowerCase(Locale.ENGLISH))) {
                for (String varyingName : VARYING_TEXT_TYPES) {
                    DBSDataType varyingType = dataTypeProvider.getLocalDataType(varyingName);
                    if (varyingType != null) {
                        typeName = varyingType.getTypeName();
                        typeNameLower = typeName.toLowerCase(Locale.ENGLISH);
                        dataKind = varyingType.getDataKind();
                        break;
                    }
                }
            }
        }

        // Get type modifiers from target datasource
        if (addModifiers && objectContainer != null) {
            DBPDataSource dataSource = objectContainer.getDataSource();
            SQLDialect dialect = dataSource.getSQLDialect();
            SQLDataTypeConverter converter = DBUtils.getAdapter(SQLDataTypeConverter.class, dialect);
            DBSTypedObject digits = converter != null && converter.takesAnyScale() ? srcTypedObject : getCommonDigits(srcTypedObject);
            String modifiers = dialect.getColumnTypeModifiers(dataSource, digits, typeName, dataKind);
            if (modifiers != null) {
                typeName += modifiers;
            } else if (!isTextWithoutLength(srcTypedObject) &&
                (VARCHAR_DATA_TYPE.equals(typeNameLower) || VARCHAR2_DATA_TYPE.equals(typeNameLower))
            ) {
                // Default max length value for varchar column, because many databases do not support varchar without modifiers.
                // Not for a text without a length: a made up one refuses its longer values.
                // VARCHAR2 - is a special Oracle and Oracle-based databases case.
                typeName += "(" + DEFAULT_VARCHAR_LENGTH + ")";
            }
        }
        return typeName;
    }

    /**
     * The digits of a decimal as every database takes them. numeric(10,-1) holds 99999999990 and numeric(3,5) holds 0.00999, but most
     * databases refuse a scale below 0 or above the precision.
     */
    @NotNull
    private static DBSTypedObject getCommonDigits(@NotNull DBSTypedObject type) {
        if (!isDecimalWithPrecision(type) || type.getScale() == null || type.getScale() < MIN_DECIMAL_SCALE) {
            return type;
        }
        int precision = type.getPrecision();
        int scale = type.getScale();
        if (scale >= 0 && scale <= precision) {
            return type;
        }
        return new SimpleTypedObject(type.getTypeName()) {
            @Override
            public int getTypeID() {
                return type.getTypeID();
            }

            @NotNull
            @Override
            public DBPDataKind getDataKind() {
                return type.getDataKind();
            }

            @NotNull
            @Override
            public Integer getPrecision() {
                return scale < 0 ? precision - scale : scale;
            }

            @NotNull
            @Override
            public Integer getScale() {
                return Math.max(scale, 0);
            }
        };
    }

    private static boolean isTextWithoutLength(@NotNull DBSTypedObject type) {
        long maxLength = type.getMaxLength();
        return type.getDataKind() == DBPDataKind.STRING && (maxLength <= 0 || maxLength == Integer.MAX_VALUE || maxLength == Long.MAX_VALUE);
    }

    /**
     * Whether no text of more characters than {@link DBSTypedObject#getMaxLength} fits a column of the type. By the names of the
     * types that take a length: the length of the other texts has another meaning or none (uuid, enum). It may count bytes
     * (SQL Server varchar, Oracle VARCHAR2(5 BYTE)), and no character takes less than one.
     */
    public static boolean isTextWithLength(@NotNull DBSTypedObject type) {
        String typeName = SQLUtils.stripColumnTypeModifiers(type.getTypeName()).trim().toLowerCase(Locale.ENGLISH);
        return type.getDataKind() == DBPDataKind.STRING && type.getMaxLength() > 0 &&
            (PADDED_TEXT_TYPES.contains(typeName) || VARYING_TEXT_TYPES.contains(typeName) || OTHER_TEXT_TYPES_WITH_LENGTH.contains(typeName));
    }

    /**
     * By the type the driver tells: SQLite's is VARCHAR for CHAR(5) too.
     */
    private static boolean isVaryingText(@NotNull DBSTypedObject type) {
        return type.getDataKind() == DBPDataKind.STRING && switch (type.getTypeID()) {
            case Types.VARCHAR, Types.NVARCHAR, Types.LONGVARCHAR, Types.LONGNVARCHAR -> true;
            default -> false;
        };
    }

    /**
     * @return the columns of the primary, unique and foreign keys and of the indexes
     */
    @NotNull
    public static Set<DBSEntityAttribute> getKeyColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<Object> keys = new ArrayList<>(CommonUtils.safeCollection(table.getConstraints(monitor)));
        keys.addAll(CommonUtils.safeCollection(table.getAssociations(monitor)));
        if (table instanceof DBSTable withIndexes) {
            keys.addAll(CommonUtils.safeCollection(withIndexes.getIndexes(monitor)));
        }
        Set<DBSEntityAttribute> columns = new HashSet<>();
        for (Object key : keys) {
            if (key instanceof DBSEntityReferrer referrer) {
                for (DBSEntityAttributeRef ref : CommonUtils.safeCollection(referrer.getAttributeReferences(monitor))) {
                    columns.add(ref.getAttribute());
                }
            }
        }
        return columns;
    }

    private static boolean isLongerThanTargetTexts(@NotNull DBSTypedObject type, @NotNull DBSObject target) {
        DBPDataSource dataSource = target.getDataSource();
        return type.getDataKind() == DBPDataKind.STRING && dataSource != null
            && dataSource.getDataSourceFeature(DBPDataSource.FEATURE_MAX_STRING_LENGTH) instanceof Number limit
            && limit.longValue() > 0 && type.getMaxLength() > limit.longValue();
    }

    /**
     * The type of the target for texts of any length, null if none is known by its name.
     */
    @Nullable
    public static DBSDataType findLongTextType(@NotNull DBPDataTypeProvider dataTypeProvider) {
        Map<String, DBSDataType> types = new LinkedHashMap<>();
        for (DBSDataType type : dataTypeProvider.getLocalDataTypes()) {
            if (type.getDataKind() == DBPDataKind.STRING || type.getDataKind() == DBPDataKind.CONTENT) {
                types.put(type.getTypeName().toLowerCase(Locale.ENGLISH), type);
            }
        }
        return Stream.concat(
                Stream.of(TEXT_DATA_TYPE),
                Stream.concat(types.keySet().stream().filter(name -> name.endsWith(TEXT_DATA_TYPE)), LONG_TEXT_TYPES.stream()))
            .map(types::get)
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
    }

    /**
     * Value range rank of an integer or floating point type, {@link #RANK_NONE} for other types.
     * JDBC FLOAT is double precision unless its (binary) precision says otherwise; PostgreSQL reports float4 as FLOAT.
     * A FLOAT without precision counts as double for a source (keeps every value) and as single precision for a target
     * (Oracle BINARY_FLOAT reports FLOAT without precision).
     */
    private static int getNumericRank(int typeID, @Nullable Integer precision, @Nullable String fullTypeName, boolean target) {
        int rank = switch (typeID) {
            case Types.TINYINT -> RANK_TINYINT;
            case Types.SMALLINT -> RANK_SMALLINT;
            case Types.INTEGER -> RANK_INTEGER;
            case Types.BIGINT -> RANK_BIGINT;
            case Types.REAL -> RANK_REAL;
            case Types.DOUBLE -> RANK_DOUBLE;
            case Types.FLOAT -> {
                if (precision == null || precision <= 0) {
                    yield target ? RANK_REAL : RANK_DOUBLE;
                }
                yield precision <= MAX_REAL_BINARY_PRECISION ? RANK_REAL : RANK_DOUBLE;
            }
            default -> RANK_NONE;
        };
        if (TYPE_NAME_OID.equals(fullTypeName)) {
            // PostgreSQL reports its unsigned object number of 4 bytes as INTEGER
            return RANK_BIGINT;
        }
        if (rank != RANK_NONE && rank < FLOAT_RANK_BASE
            && CommonUtils.notEmpty(fullTypeName).toLowerCase(Locale.ENGLISH).contains(UNSIGNED_MODIFIER)) {
            // An unsigned integer needs the next signed type (MySQL INT UNSIGNED holds 4294967295). None is wider than BIGINT
            rank = Math.min(rank + 1, RANK_BIGINT);
        }
        return rank;
    }

    /**
     * Whether each value of a decimal type has its own number of decimals: Oracle NUMBER, PostgreSQL numeric, DECFLOAT.
     */
    public static boolean isDecimalWithoutPrecision(@NotNull DBSTypedObject type) {
        return isDecimalFloat(type) ||
            (type.getTypeID() == Types.NUMERIC || type.getTypeID() == Types.DECIMAL) && CommonUtils.toInt(type.getPrecision()) <= 0;
    }

    /**
     * Whether a decimal type fixes the number of decimals: NUMBER(10,2), DECIMAL(65,30).
     */
    public static boolean isDecimalWithPrecision(@NotNull DBSTypedObject type) {
        return (type.getTypeID() == Types.NUMERIC || type.getTypeID() == Types.DECIMAL) && !isDecimalWithoutPrecision(type);
    }

    /**
     * The integer type for a column that is to number its rows, when the target can't number the type it is mapped to. MySQL (1063)
     * and PostgreSQL number integers only, SQL Server decimals without decimals too (2749). A source type without precision is mapped
     * to one with decimals.
     *
     * @param mappedType the type that {@link #mapTargetDataType} gives the column, with its digits
     * @return null if the column can keep the mapped type, or the databases are others
     */
    @Nullable
    public static String getNumberingType(@NotNull DBPDataSource target, @NotNull DBSTypedObject source, @NotNull String mappedType) {
        String dialect = target.getSQLDialect().getDialectId();
        boolean integersOnly = MYSQL_DIALECT_ID.equals(dialect) || POSTGRESQL_DIALECT_ID.equals(dialect);
        boolean refused = (integersOnly || SQL_SERVER_DIALECT_ID.equals(dialect)) && isDecimalWithoutPrecision(source)
            || integersOnly && WHOLE_DECIMAL_PATTERN.matcher(mappedType).matches();
        return refused ? TYPE_NAME_BIGINT : null;
    }

    /**
     * Whether a type of numbers takes no fraction: INT, and also NUMBER(10,0) or INTEGER of Oracle, whose servers round it.
     */
    public static boolean isWholeNumberType(@NotNull DBSTypedObject type) {
        return switch (type.getTypeID()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> true;
            // One bit is a truth value: any number but 0 is true
            case Types.BIT -> CommonUtils.toInt(type.getPrecision()) > 1;
            case Types.NUMERIC, Types.DECIMAL -> type.getScale() != null && type.getScale() <= 0 && (isDecimalWithPrecision(type)
                || type instanceof DBSEntityAttribute column && column.getImpliedPrecision() != null);
            default -> false;
        };
    }

    /**
     * Whether the type is DECFLOAT. Its precision, DECFLOAT(20) too, limits the digits of a value but not where the decimal point
     * is, and the scale 0 that drivers give says nothing.
     */
    public static boolean isDecimalFloat(@NotNull DBSTypedObject type) {
        return TYPE_NAME_DECFLOAT.equalsIgnoreCase(SQLUtils.stripColumnTypeModifiers(type.getTypeName()));
    }

    /**
     * Whether a column keeps enough of a number for a copy that did not ask for the column's type: all digits before the decimal
     * point, and 15 significant digits if not every digit. A double keeps as many.
     *
     * @param value also a text, as some drivers give NaN and Infinity
     */
    public static boolean isNumberHeld(@NotNull DBSTypedObject column, @Nullable Object value) {
        boolean fixed = isDecimalWithPrecision(column);
        if (!fixed && !(column instanceof DBSLimitedDecimal)) {
            return true;
        }
        BigDecimal number;
        if (value instanceof Double || value instanceof Float) {
            double floating = ((Number) value).doubleValue();
            if (!Double.isFinite(floating)) {
                return false;
            }
            number = new BigDecimal(value.toString());
        } else if (value instanceof BigDecimal decimal) {
            number = decimal;
        } else if (value instanceof BigInteger integer) {
            number = new BigDecimal(integer);
        } else if (value instanceof Long || value instanceof Integer) {
            number = BigDecimal.valueOf(((Number) value).longValue());
        } else {
            return !(value instanceof String text && NOT_FINITE_NUMBERS.contains(text.toLowerCase(Locale.ENGLISH)));
        }
        if (!fixed) {
            return isNumberKept((DBSLimitedDecimal) column, number);
        }
        if (number.signum() == 0) {
            return true;
        }
        number = number.stripTrailingZeros();
        int scale = CommonUtils.toInt(column.getScale());
        return number.precision() - number.scale() <= CommonUtils.toInt(column.getPrecision()) - scale && isEnoughKept(number, scale);
    }

    /**
     * {@link #isNumberHeld} for a column whose declared digits, if it has any, mean nothing to the database: SQLite keeps 12.345 in a
     * DECIMAL(10,2).
     */
    public static boolean isNumberKept(@NotNull DBSLimitedDecimal column, @NotNull BigDecimal number) {
        if (number.signum() == 0) {
            return true;
        }
        BigDecimal digits = number.stripTrailingZeros();
        Integer keptScale = column.getKeptScale(digits);
        return keptScale != null && isEnoughKept(digits, keptScale);
    }

    private static boolean isEnoughKept(@NotNull BigDecimal number, int keptScale) {
        return number.scale() <= keptScale ||
            keptScale >= 0 && number.precision() - number.scale() + keptScale >= MIN_KEPT_DIGITS;
    }

    /**
     * Gives a new column the digits of its source, for a target type that was found without them. A scale without a precision is
     * left out: the driver of SQLite tells 10 for NUMERIC, which limits nothing. Oracle does hold NUMBER(*,2) to its scale, but
     * such a column comes with the digits in the name of the target type ({@link DBSEntityAttribute#getImpliedPrecision}).
     *
     * Digits that the target can't have are left out as well: a target type without digits was chosen for them.
     *
     * @param maxLength the length of the source as the mapping has it
     */
    public static void copyDigits(@NotNull DBSTypedObject source, long maxLength, @NotNull DBSTypedObjectExt2 newColumn) {
        boolean noDigits = isDecimalWithoutPrecision(source) ||
            newColumn instanceof DBSObject column && column.getDataSource() != null && isDecimalTooWide(source, column.getDataSource());
        newColumn.setMaxLength(noDigits ? 0 : maxLength);
        newColumn.setPrecision(noDigits ? null : source.getPrecision());
        newColumn.setScale(noDigits ? null : source.getScale());
    }

    /**
     * Whether a decimal type has more digits than any decimal type of the target, so that a new column gets others.
     */
    public static boolean isDecimalTooWide(@NotNull DBSTypedObject source, @NotNull DBPDataSource target) {
        return mapWideDecimal(target.getSQLDialect(), source) != null;
    }

    /**
     * The decimal type for a source with more digits than the target keeps.
     *
     * @return null if the target can have the digits, or its dialect doesn't tell how many it keeps
     */
    @Nullable
    private static String mapWideDecimal(@NotNull SQLDialect targetDialect, @NotNull DBSTypedObject source) {
        SQLDataTypeConverter converter = DBUtils.getAdapter(SQLDataTypeConverter.class, targetDialect);
        String unlimitedType = converter == null ? null : converter.getUnlimitedDecimalType();
        SQLDataTypeConverter.DecimalLimits limits = converter == null ? null : converter.getDecimalLimits();
        if (unlimitedType == null || limits == null || !isDecimalWithPrecision(source)) {
            return null;
        }
        DBSTypedObject digits = converter.takesAnyScale() ? source : getCommonDigits(source);
        int precision = CommonUtils.toInt(digits.getPrecision());
        int scale = CommonUtils.toInt(digits.getScale());
        if (precision <= limits.precision() && scale <= limits.scale()) {
            return null;
        }
        String typeName = SQLUtils.stripColumnTypeModifiers(unlimitedType);
        if (scale <= 0) {
            return typeName + "(" + limits.precision() + "," + scale + ")";
        }
        if (unlimitedType.equals(typeName)) {
            return typeName;
        }
        // The digits before the decimal point are kept first: without them no number of that size fits
        int wholeDigits = Math.max(precision - scale, 0);
        int keptScale = Math.min(scale, Math.max(limits.commonScale(), Math.min(limits.scale(), limits.precision() - wholeDigits)));
        return typeName + "(" + Math.min(wholeDigits + keptScale, limits.precision()) + "," + keptScale + ")";
    }

    private static boolean isSameRankGroup(int rank1, int rank2) {
        return rank1 != RANK_NONE && rank2 != RANK_NONE && (rank1 < FLOAT_RANK_BASE) == (rank2 < FLOAT_RANK_BASE);
    }

    private static boolean isNarrowerNumericType(@NotNull DBSDataType targetType, int sourceRank) {
        int targetRank = getNumericRank(targetType.getTypeID(), targetType.getPrecision(), targetType.getTypeName(), true);
        return isSameRankGroup(targetRank, sourceRank) && targetRank < sourceRank;
    }

    /**
     * Finds the target type for a numeric source whose type name the target does not know (or knows as a narrower
     * type): the smallest integer or floating point type holding the source range, the target decimal type for a
     * decimal source with explicit precision (Oracle NUMBER(12,2)), or double precision for a decimal source without
     * precision (Oracle NUMBER). Returns null when the target has no such type,
     * then the name based search of {@link #mapTargetDataType} applies.
     */
    @Nullable
    private static DBSDataType findNumericTargetType(
        @NotNull DBPDataTypeProvider dataTypeProvider,
        @NotNull DBSTypedObject source,
        int sourceRank
    ) {
        if (isDecimalWithoutPrecision(source)) {
            // A decimal without precision (Oracle NUMBER, PostgreSQL numeric) holds any scale: a fixed-scale type
            // or an integer (the name search picked int) would cut the fraction, double precision keeps the value
            // approximately
            sourceRank = RANK_DOUBLE;
        } else if (sourceRank == RANK_NONE) {
            int typeID = source.getTypeID();
            if (typeID != Types.NUMERIC && typeID != Types.DECIMAL) {
                return null;
            }
            return findDecimalType(dataTypeProvider);
        }
        DBSDataType bestType = null;
        int bestRank = Integer.MAX_VALUE;
        for (String name : sourceRank < FLOAT_RANK_BASE ? INTEGER_TYPE_NAMES : FLOAT_TYPE_NAMES) {
            DBSDataType type = dataTypeProvider.getLocalDataType(name);
            if (type == null || type.getDataKind() != DBPDataKind.NUMERIC) {
                continue;
            }
            int rank = getNumericRank(type.getTypeID(), type.getPrecision(), type.getTypeName(), true);
            if (isSameRankGroup(rank, sourceRank) && rank >= sourceRank && rank < bestRank) {
                bestType = type;
                bestRank = rank;
            }
        }
        return bestType;
    }

    @Nullable
    private static DBSDataType findDecimalType(@NotNull DBPDataTypeProvider dataTypeProvider) {
        for (String name : DECIMAL_TYPE_NAMES) {
            DBSDataType type = dataTypeProvider.getLocalDataType(name);
            if (type != null && type.getDataKind() == DBPDataKind.NUMERIC) {
                return type;
            }
        }
        return null;
    }

    /**
     * True for a date-time type that keeps a time zone or an offset: PostgreSQL timestamptz, Oracle
     * TIMESTAMP WITH (LOCAL) TIME ZONE, SQL Server datetimeoffset. Their drivers report different JDBC types, so the
     * name is checked too.
     */
    public static boolean isTimestampWithTimeZone(@NotNull DBSTypedObject type) {
        if (type.getDataKind() != DBPDataKind.DATETIME) {
            return false;
        }
        if (type.getTypeID() == Types.TIMESTAMP_WITH_TIMEZONE) {
            return true;
        }
        String name = CommonUtils.notEmpty(type.getTypeName()).toLowerCase(Locale.ENGLISH);
        return name.equals("timestamptz") || name.equals("datetimeoffset") || (name.startsWith("timestamp") && name.contains("time zone"));
    }

    /**
     * True for a date-time type with date and time parts (JDBC TIMESTAMP, which includes Oracle DATE), with or
     * without a time zone. Dialect type converters map these to their widest date-time type because the type with the
     * same name can be narrower (MySQL TIMESTAMP ends in 2038, SQL Server datetime has 1/300 s precision).
     */
    public static boolean isTimestamp(@NotNull DBSTypedObject type) {
        return type.getDataKind() == DBPDataKind.DATETIME && (type.getTypeID() == Types.TIMESTAMP || isTimestampWithTimeZone(type));
    }

    /**
     * The length of the text column that holds every value of a type whose values other databases can only keep as text. The
     * type converter of the target's dialect chooses the text type: here only the length is known.
     *
     * @return the most characters a value has, 0 if that isn't known (the target's type for texts of any length is needed),
     *     null for a type that isn't one of these
     */
    @Nullable
    public static Integer getForeignTextLength(@NotNull DBSTypedObject source, @Nullable DBPDataTypeProvider targetTypeProvider) {
        String typeName = SQLUtils.stripColumnTypeModifiers(CommonUtils.notEmpty(source.getTypeName())).toLowerCase(Locale.ENGLISH);
        if (typeName.startsWith("interval")) {
            if (source.getDataKind() == DBPDataKind.STRING && ORACLE_INTERVAL_PATTERN.matcher(source.getTypeName()).matches()) {
                // The most digits: -999999999-11 and -999999999 23:59:59.999999999
                return typeName.startsWith("interval year") ? 13 : 29;
            }
            // PostgreSQL, 92 at most in the longest of its output styles, H2, and SQLite, whose column may hold any text
            return 100;
        }
        switch (typeName) {
            case "uuid", "geometry", "geography", "linestring", "multipoint", "multilinestring", "multipolygon", "geometrycollection",
                 "geomcollection":
                // Not a text everywhere: the dialect of the target knows whether it has a type for geometries
                return null;
            case "point", "polygon":
                if (source instanceof DBSObject object && object.getDataSource() != null
                    && MYSQL_DIALECT_ID.equals(object.getDataSource().getSQLDialect().getDialectId())
                ) {
                    // A geometry. The types of PostgreSQL with these names are only numbers
                    return null;
                }
                break;
            case "vector":
                DBSDataType targetType = targetTypeProvider == null ? null : targetTypeProvider.getLocalDataType(typeName);
                if (targetType != null && DBPDataKind.canConsume(source.getDataKind(), targetType.getDataKind())) {
                    return null;
                }
                break;
            case "char", "\"char\"":
                if (source.getDataKind() == DBPDataKind.OBJECT) {
                    // PostgreSQL "char": one byte, written as \377 above ASCII
                    return 4;
                }
                break;
            case "inet", "cidr":
                // An IPv6 address with an IPv4 tail and a prefix length
                return 49;
            case "inet6":
                return 45;
            case "inet4":
                return 15;
            case "macaddr", "pg_lsn":
                return 17;
            case "macaddr8":
                return 23;
            case "xid", "cid":
                return 10;
            case "xid8":
                return 20;
            case "tid":
                // (4294967295,65535)
                return 18;
            case "timetz", "time with time zone":
                // 23:59:59.999999+15:59:59
                return targetTypeProvider != null && targetTypeProvider.getLocalDataType(typeName) != null ? null : 24;
            case "rowid":
                return 18;
            case "urowid", "tsvector", "tsquery":
                return 0;
            case "bit", "varbit":
                if (source.getTypeID() == Types.BIT) {
                    // A number in MySQL, a true or false value in SQL Server
                    return null;
                }
                // PostgreSQL: a string of 0 and 1
                long length = source.getMaxLength();
                return length > 0 && length < Integer.MAX_VALUE ? (int) length : 0;
        }
        return switch (source.getDataKind()) {
            case ARRAY, STRUCT, OBJECT -> 0;
            default -> null;
        };
    }

    /**
     * Precision and scale, in parentheses, of the decimal column that holds every value of a money type, null for another type.
     * The types of the same name differ: SQL Server's has four decimals, PostgreSQL's as many as the server's lc_monetary says.
     */
    @Nullable
    public static String getMoneyModifiers(@NotNull DBSTypedObject source) {
        String typeName = CommonUtils.notEmpty(source.getTypeName()).toLowerCase(Locale.ENGLISH);
        if (!typeName.equals("money") && !typeName.equals("smallmoney")) {
            return null;
        }
        int precision = CommonUtils.toInt(source.getPrecision());
        return precision > 0 ? "(" + precision + "," + CommonUtils.toInt(source.getScale()) + ")" : MONEY_MODIFIERS_ANY_SCALE;
    }

    /**
     * Whether the values of a character type that the driver reports as fixed differ in length: MySQL reports ENUM and SET as
     * CHAR. A type that pads would add spaces to them.
     */
    public static boolean isEnumOrSet(@NotNull DBSTypedObject type) {
        String typeName = SQLUtils.stripColumnTypeModifiers(CommonUtils.notEmpty(type.getTypeName())).toLowerCase(Locale.ENGLISH);
        return type.getDataKind() == DBPDataKind.STRING && (typeName.equals("enum") || typeName.equals("set"));
    }

    /**
     * Get name of the attribute

     * @param attribute to get name of
     * @return attribute name
     */
    public static String getAttributeName(@NotNull DBSAttributeBase attribute) {
        return getAttributeName(attribute, DBPAttributeReferencePurpose.UNSPECIFIED);
    }

    /**
     * Get name of the attribute

     * @param attribute to get name of
     * @param purpose of the name usage
     * @return attribute name
     */
    public static String getAttributeName(@NotNull DBSAttributeBase attribute, DBPAttributeReferencePurpose purpose) {
        if (attribute instanceof DBDAttributeBindingMeta bindingMeta) {
            // For top-level query bindings we need to use table columns name instead of alias.
            // For nested attributes we should use aliases

            // Entity attribute obtain commented because it broke complex attributes full name construction
            // We can't use entity attr because only particular query metadata contains real structure
            DBSEntityAttribute entityAttribute = bindingMeta.getEntityAttribute();
            if (entityAttribute != null) {
                attribute = entityAttribute;
            }
        }
        // Do not quote pseudo attribute name
        return DBUtils.isPseudoAttribute(attribute)
            ? attribute.getName()
            : DBUtils.getObjectFullName(attribute, DBPEvaluationContext.DML);
    }

    /**
     * Why no statement that changes data may name the column, or null: a dialect whose names are not known to be plain
     * ({@link SQLDialect#isObjectNamePlain}) writes a name in quotes as it is, so the column {@code "v"} becomes {@code v}, and the
     * statement would set or compare that column if the table has it.
     */
    @Nullable
    public static String getWriteRefusal(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute attribute) throws DBException {
        DBPDataSource dataSource = attribute.getDataSource();
        SQLDialect dialect = dataSource == null ? null : dataSource.getSQLDialect();
        String name = attribute.getName();
        if (dialect == null || dialect.isObjectNamePlain() || !dialect.isQuotedIdentifier(name)) {
            return null;
        }
        DBSEntity table = attribute.getParentObject();
        DBSEntityAttribute other = table.getAttribute(monitor, dialect.getUnquotedIdentifier(name));
        return other == null || other == attribute ? null : NLS.bind(
            ModelMessages.column_written_as_other,
            new Object[] {DBUtils.getObjectFullName(table, DBPEvaluationContext.UI), name, other.getName()});
    }

    /**
     * Two of the names, as the database stores them, that a table of the container can't have both.
     *
     * @return their positions, or null
     */
    @Nullable
    public static int[] findSameColumnNames(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject container,
        @NotNull List<String> names
    ) throws DBException {
        DBSColumnNameComparator comparator = container instanceof DBSColumnNameComparator own ? own
            : DBUtils.getParentOfType(DBSColumnNameComparator.class, container);
        if (comparator != null) {
            return comparator.findSameColumnNames(monitor, names);
        }
        return findSameColumnNames(SQLUtils.getDialectFromObject(container), names);
    }

    /**
     * As {@link #findSameColumnNames(DBRProgressMonitor, DBSObject, List)}, by the rule of the dialect alone.
     */
    @Nullable
    public static int[] findSameColumnNames(@NotNull SQLDialect dialect, @NotNull List<String> names) {
        for (int i = 1; i < names.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (dialect.isSameColumnName(names.get(j), names.get(i))) {
                    return new int[] {j, i};
                }
            }
        }
        return null;
    }

    /**
     * Refuses to change data by a statement that names one of the columns ({@link #getWriteRefusal}).
     */
    public static void checkWrittenNames(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSAttributeBase... attributes
    ) throws DBCException {
        for (DBSAttributeBase attribute : attributes) {
            DBSAttributeBase column = attribute instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : attribute;
            if (column instanceof DBSEntityAttribute entityAttribute) {
                String refusal;
                try {
                    refusal = getWriteRefusal(monitor, entityAttribute);
                } catch (DBException e) {
                    throw new DBCException("Error reading the columns of table '" + entityAttribute.getParentObject().getName() + "'", e);
                }
                if (refusal != null) {
                    throw new DBCException(refusal);
                }
            }
        }
    }

    public static boolean isConnectedContainer(DBPObject parent) {
        return !(parent instanceof DBSInstanceLazy il) || il.isInstanceConnected();
    }

    public static List<DBSObject> getRelatedDBSEntities(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject dbsObject
    ) throws DBException {
        var result = new LinkedHashSet<DBSObject>();
        if (dbsObject instanceof DBSEntity mainEntity) {
            result.add(mainEntity);
            try {
                var associations = DBVUtils.getAllAssociations(monitor, mainEntity);
                for (var assoc : associations) {
                    var associatedEntity = assoc.getAssociatedEntity();
                    if (associatedEntity != null) {
                        result.add(associatedEntity);
                    }
                }
            } catch (DBException e) {
                log.warn("Can't load associations for " + mainEntity.getName(), e);
            }
            var references = DBVUtils.getAllReferences(monitor, mainEntity);
            for (var ref : references) {
                var parent = ref.getParentObject();
                result.add(parent);
            }
        } else if (dbsObject instanceof DBSObjectContainer container) {
            var children = container.getChildren(monitor);
            if (children != null) {
                for (var child : children) {
                    if (child instanceof DBSEntity resultChild) {
                        result.add(resultChild);
                    }
                }
            }
        }

        return result.stream().toList();
    }

    public static boolean isSchemasSupported(@NotNull DBPDataSourceContainer dataSourceContainer) {
        DBCExecutionContext defaultContext = DBUtils.getDefaultContext(dataSourceContainer, false);
        if (defaultContext != null) {
            DBCExecutionContextDefaults<?,?> contextDefaults = defaultContext.getContextDefaults();
            if (contextDefaults != null) {
                if (contextDefaults.getDefaultSchema() != null || contextDefaults.getDefaultCatalog() != null ||
                    contextDefaults.supportsSchemaChange() || contextDefaults.supportsCatalogChange()
                ) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    public static DBSSchema getObjectSchema(@NotNull DBSObject dbsObject) {
        if (dbsObject instanceof DBSSchema schema) {
            return schema;
        }
        DBSObject parent = dbsObject;
        while (parent != null) {
            if (parent instanceof DBSSchema schema) {
                return schema;
            }
            parent = parent.getParentObject();
        }
        return null;
    }

    /**
     * Retrieves the schema name associated with the provided database object.
     */
    @Nullable
    public static String getObjectSchemaName(@NotNull DBSObject dbsObject) {
        DBSSchema schema = getObjectSchema(dbsObject);
        return schema == null ? null : schema.getName();
    }

    @Nullable
    public static DBSCatalog getObjectCatalog(@NotNull DBSObject dbsObject) {
        if (dbsObject instanceof DBSCatalog catalog) {
            return catalog;
        } else if (dbsObject instanceof DBSSchema) {
            DBSObject parent = dbsObject.getParentObject();
            if (parent instanceof DBSCatalog catalog) {
                return catalog;
            }
        }

        DBSObject parent = dbsObject;
        while (parent != null) {
            if (parent instanceof DBSCatalog catalog) {
                return catalog;
            }
            parent = parent.getParentObject();
        }

        return null;
    }

    /**
     * Retrieves the catalog name associated with the provided database object.
     */
    @Nullable
    public static String getObjectCatalogName(@NotNull DBSObject dbsObject) {
        DBSCatalog catalog = getObjectCatalog(dbsObject);
        return catalog == null ? null : catalog.getName();
    }

    public static boolean isPrimaryKey(@NotNull DBSTableColumn column) {
        var monitor = new VoidProgressMonitor();
        try {
            return matchesColumnInRefs(
                monitor,
                column,
                referrers(column.getParentObject().getConstraints(monitor), DBSEntityConstraintType.PRIMARY_KEY)
            );
        } catch (DBException e) {
            log.debug("Error reading primary key constraints for column: " + column.getName(), e);
            return false;
        }
    }

    public static boolean isForeignKey(@NotNull DBSTableColumn column) {
        var monitor = new VoidProgressMonitor();
        try {
            return matchesColumnInRefs(
                monitor,
                column,
                referrers(column.getParentObject().getAssociations(monitor), DBSEntityConstraintType.FOREIGN_KEY)
            );
        } catch (DBException e) {
            log.debug("Error reading foreign key associations for column: " + column.getName(), e);
            return false;
        }
    }

    @NotNull
    public static List<DBSEntityAssociation> readReferences(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity singleSource,
        @NotNull Function<DBSEntityAttribute, DBDAttributeBinding> attributeBindingFunction
    ) throws DBException {
        List<DBSEntityAssociation> references = new ArrayList<>();
        monitor.beginTask("Read references", 1);
        Collection<? extends DBSEntityAssociation> refs = DBVUtils.getAllReferences(monitor, singleSource);
        {
            monitor.beginTask("Check references", refs.size());
            for (DBSEntityAssociation ref : refs) {
                if (monitor.isCanceled()) {
                    return references;
                }
                monitor.subTask("Check references " + ref.getName());
                boolean allMatch = true;
                if (ref.getReferencedConstraint() instanceof DBSEntityReferrer) {
                    List<DBSEntityAttribute> referencedAttributes = DBUtils.getReferencedAttributes(monitor, ref);
                    if (referencedAttributes.isEmpty()) {
                        allMatch = false;
                    }
                    for (DBSEntityAttribute attribute : referencedAttributes) {
                        if (attributeBindingFunction.apply(attribute) == null) {
                            // Attribute is not in the list - skip this association
                            allMatch = false;
                            break;
                        }
                    }
                }
                if (allMatch) {
                    references.add(ref);
                }
                monitor.worked(1);
            }
        }
        monitor.done();
        return references;
    }

    @NotNull
    public static List<DBSEntityAssociation> readAssociations(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity singleSource,
        @NotNull Function<DBSEntityAttribute, DBDAttributeBinding> attributeBindingFunction
    ) throws DBException {
        List<DBSEntityAssociation> associations = new ArrayList<>();
        monitor.beginTask("Read associations", 1);
        Collection<? extends DBSEntityAssociation> fks = singleSource.getAssociations(monitor);
        if (fks != null) {
            monitor.beginTask("Check associations", fks.size());
            for (DBSEntityAssociation fk : fks) {
                if (monitor.isCanceled()) {
                    return associations;
                }
                monitor.subTask("Check association " + fk.getName());
                boolean allMatch = true;
                if (fk instanceof DBSEntityReferrer && fk.getReferencedConstraint() != null) {
                    for (DBSEntityAttributeRef ownAttr : ((DBSEntityReferrer) fk).getAttributeReferences(monitor)) {
                        if (attributeBindingFunction.apply(ownAttr.getAttribute()) == null) {
                            // Attribute is not in the list - skip this association
                            allMatch = false;
                            break;
                        }
                    }
                }
                if (allMatch) {
                    associations.add(fk);
                }
                monitor.worked(1);
            }
        }
        monitor.done();
        return associations;
    }

    @NotNull
    public static DBSEntityAssociation findForwardAssociationByName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity sourceEntity,
        @NotNull String associationName
    ) throws DBException {
        Collection<? extends DBSEntityAssociation> foreignKeys = sourceEntity.getAssociations(monitor);
        if (foreignKeys != null) {
            for (DBSEntityAssociation foreignKey : foreignKeys) {
                if (CommonUtils.equalObjects(associationName, foreignKey.getName())) {
                    return foreignKey;
                }
            }
        }
        throw new DBException("Association '" + associationName + "' not found in entity [" + sourceEntity.getName() + "]");
    }

    @NotNull
    public static DBSEntityAssociation findReverseAssociationByName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity sourceEntity,
        @NotNull String associationName
    ) throws DBException {
        for (DBSEntityAssociation reverseRef : DBVUtils.getAllReferences(monitor, sourceEntity)) {
            if (CommonUtils.equalObjects(associationName, reverseRef.getName())) {
                return reverseRef;
            }
        }
        throw new DBException("Reverse reference '" + associationName + "' not found in entity [" + sourceEntity.getName() + "]");
    }

    private static boolean matchesColumnInRefs(
        @Nullable DBRProgressMonitor monitor,
        @NotNull DBSTableColumn column,
        @NotNull Stream<DBSEntityReferrer> referrers
    ) {
        return referrers
            .flatMap(ref -> safeRefs(monitor, ref))
            .anyMatch(r -> r.getAttribute() == column);
    }

    @NotNull
    private static Stream<? extends DBSEntityAttributeRef> safeRefs(
        @Nullable DBRProgressMonitor monitor,
        @NotNull DBSEntityReferrer ref
    ) {
        try {
            List<? extends DBSEntityAttributeRef> refs = ref.getAttributeReferences(monitor);
            return refs == null ? Stream.empty() : refs.stream();
        } catch (DBException e) {
            log.debug("Failed to read attribute references for constraint: " + ref.getName(), e);
            return Stream.empty();
        }
    }

    @NotNull
    private static Stream<DBSEntityReferrer> referrers(
        @Nullable Collection<? extends DBSEntityConstraint> refs,
        @NotNull DBSEntityConstraintType filter)  {

        if (refs == null || refs.isEmpty()) {
            return Stream.empty();
        }
        return refs.stream()
            .filter(a -> a.getConstraintType() == filter)
            .filter(DBSEntityReferrer.class::isInstance)
            .map(DBSEntityReferrer.class::cast);
    }

}
