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
package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLMessages;
import com.seizia.chromite.ext.mysql.model.MySQLCharset;
import com.seizia.chromite.ext.mysql.model.MySQLColumnCheck;
import com.seizia.chromite.ext.mysql.model.MySQLLostLabel;
import com.seizia.chromite.ext.mysql.model.MySQLNarrowedColumn;
import com.seizia.chromite.ext.mysql.model.MySQLTable;
import com.seizia.chromite.ext.mysql.model.MySQLTableBase;
import com.seizia.chromite.ext.mysql.model.MySQLTableColumn;
import com.seizia.chromite.ext.mysql.model.MySQLTableConstraint;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPOrderedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEObjectReorderer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.prop.DBECommandComposite;
import com.seizia.chromite.model.edit.prop.DBECommandDeleteObject;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableColumnManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Types;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MySQL table column manager
 *
 * 변경 이력:
 * - 2026-12-06 Chromite: 새 AUTO_INCREMENT 기본 키 확인({@link MySQLConstraintManager#tryGetColumnOfPrimaryKeyConstraintForAutoincrementColumn})이
 *   새 키만 보므로 저장 상태 인자를 뺌(앱 변경 #280, docs/chromite/swing-table-designer.md "MySQL·MariaDB 기본 키 바꾸기")
 * - 2026-12-15 Chromite: 순서 바꾸기 문장의 AFTER 열을 명령의 새 위치로 찾음: 원자적 명령 묶음(개체 탐색기 위로·아래로 이동)은 저장 뒤에야
 *   모델의 위치를 바꾸므로, 전에는 열의 지금 앞 열 뒤로 가는(바뀌지 않는) 문장이 나왔다(앱 변경 368,
 *   docs/chromite/swing-explorer-object-actions.md "열 순서 바꾸기"). 생성 열(VIRTUAL·STORED)은 옮길 수 없음
 * - 2026-12-16 Chromite: AFTER 열을 형제 목록(호출한 쪽이 이 이동 뒤의 순서로 줌)의 앞 열로 찾음. 여러 열을 한 명령 묶음으로 옮기면 모델의 위치가
 *   저장 뒤에야 바뀌어, 앞 명령이 옮긴 열을 모델의 위치로는 찾을 수 없다(앱 변경 426, docs/chromite/swing-explorer-object-actions.md "열 순서 바꾸기")
 * - 2026-12-19 Chromite: 생성 열 판단을 열의 {@link MySQLTableColumn#isGeneratedAlways()}로 옮김: 결과 그리드도 같은 판단을 쓴다
 *   (결함 460, docs/chromite/swing-grid-editing.md "데이터베이스가 만드는 열")
 * - 2026-12-27 Chromite: 생성 열의 선언에 STORED의 식을 쓰고, MariaDB가 받지 않는 NULL을 뺌. 그래서 생성 열도 옮길 수 있음. 식에 역슬래시가 있으면
 *   NO_BACKSLASH_ESCAPES인 세션에는 쓰지 않음({@link #checkBackslashEscapes}) (작업 845, docs/chromite/mysql-generated-columns.md)
 * - 2026-12-28 Chromite: 새 정의에 들어가지 않는 값이 있으면 저장의 첫 문장 전에 거절함({@link #checkBeforeSave}). strict가 아닌 서버는 값을 바꾸고
 *   경고만 한다. 열이 좁아지는 스크립트에는 주석을 씀 (작업 1071, docs/chromite/mysql-narrowed-columns.md)
 * - 2026-12-28 Chromite: MariaDB에서 NOT NULL인 열에 DEFAULT NULL을 쓰지 않음. 기본값이 없는 열을 NOT NULL로 바꾸는 저장이 늘 실패했다
 *   (작업 1102, docs/chromite/model-fixes.md "MySQL·MariaDB 열의 기본값")
 * - 2026-12-28 Chromite: MariaDB가 열의 속성 사이에 둔 쉼표를 쓰지 않음: ON UPDATE가 있는 INVISIBLE 열은 무엇을 바꿔도 거절되었다 (작업 1140,
 *   docs/chromite/schema-compare.md "MySQL과 MariaDB의 ON UPDATE")
 * - 2026-12-28 Chromite: JSON, UUID, INET4, INET6으로 바꾸는 열에 옛 형식의 문자 집합과 정렬 규칙을 쓰지 않음: MariaDB가 거절했다 (작업 1141,
 *   docs/chromite/schema-compare.md "MySQL의 JSON 열을 MariaDB로")
 * - 2026-12-29 Chromite: MariaDB 열의 CHECK를 MODIFY와 CHANGE에 다시 씀({@link MySQLColumnCheck}): 서버가 말없이 지웠다. 읽지 못하면 문장 대신 주석을
 *   쓰고 저장은 거절함. MariaDB 10.5부터 이름은 RENAME COLUMN으로 바꿈 (작업 1149, docs/chromite/mariadb-column-check.md)
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 스키마 비교가 정한 CHECK를 열의 정의에 씀. 새 CHECK는 ALGORITHM=COPY로 더함: 그러지 않으면 서버가 이미 있는 행을 확인하지
 *   않는다 (작업 1154, docs/chromite/schema-compare.md "MariaDB의 열에 붙은 CHECK")
 * - 2027-01-02 Chromite: 열의 문자 집합이 담지 못하는 ENUM과 SET의 값을 거절함({@link #findLostLabel}): 서버가 오류 없이 ?로 저장하고, 다른 값이던 행이
 *   같은 값이 된다 (작업 890, docs/chromite/mysql-narrowed-columns.md "ENUM과 SET의 값과 문자 집합")
 */
public class MySQLTableColumnManager extends SQLTableColumnManager<MySQLTableColumn, MySQLTableBase>
    implements DBEObjectRenamer<MySQLTableColumn>, DBEObjectReorderer<MySQLTableColumn>
{

    // The options follow the columns on a line of their own. Names and comments before it can't begin one with a parenthesis
    private static final Pattern TABLE_CHARSET = Pattern.compile("^\\) [^'\n]*?\\bCHARSET=(\\w+)", Pattern.MULTILINE); //$NON-NLS-1$
    // The kind of a generated column in EXTRA, with MariaDB's comma before the next attribute
    private static final Pattern GENERATED_KIND = Pattern.compile("(\\w+) GENERATED,?", Pattern.CASE_INSENSITIVE);
    // What the server keeps with a backslash in a literal: \, NUL, LF, CR and 0x1A, as they are or as bytes in hex. (A quote
    // it refuses itself.)
    private static final Pattern BACKSLASH = Pattern.compile(
        "[\\\\\\x00\\n\\r\\x1A]|\\b(?:X'|0x)(?:[0-9A-F]{2})*?(?:5C|00|0A|0D|1A)", Pattern.CASE_INSENSITIVE);

    // Types of text to the model that take no CHARACTER SET. A column that becomes one still has the one of its old type
    private static final Pattern TYPE_WITHOUT_CHARSET = Pattern.compile("(?:json|uuid|inet[46])\\b.*", Pattern.CASE_INSENSITIVE);

    // MySQLTableColumn.getCheckCondition
    private static final String PROP_CHECK_CONDITION = "checkCondition"; //$NON-NLS-1$

    private static final Set<String> REDEFINING_PROPERTIES = Set.of(
        "fullTypeName", "charset", DBConstants.PROP_ID_TYPE_NAME, DBConstants.PROP_ID_MAX_LENGTH, DBConstants.PROP_ID_REQUIRED); //$NON-NLS-1$ //$NON-NLS-2$

    private final ColumnModifier<MySQLTableColumn> MySQLDataTypeModifier = (monitor, column, sql, command) -> {
        sql.append(' ');
        String fullTypeName = column.getFullTypeName();
        String typeName = column.getTypeName();
        if (!fullTypeName.contains("(") && (typeName.equalsIgnoreCase(MySQLConstants.TYPE_VARCHAR) || typeName.equalsIgnoreCase(MySQLConstants.TYPE_VARBINARY))) {
            sql.append(typeName);
            String modifiers = SQLUtils.getColumnTypeModifiers(column.getDataSource(), column, typeName, column.getDataKind());
            if (modifiers != null) {
                sql.append(modifiers);
            }
        } else {
            sql.append(fullTypeName);
        }
    };

    private final ColumnModifier<MySQLTableColumn> CharsetModifier = (monitor, column, sql, command) -> {
        if (takesCharset(column) && column.getCharset() != null) {
            sql.append(" CHARACTER SET ").append(column.getCharset().getName()); //$NON-NLS-1$
        }
    };

    private final ColumnModifier<MySQLTableColumn> CollationModifier = (monitor, column, sql, command) -> {
        if (takesCharset(column) && column.getCollation() != null) {
            sql.append(" COLLATE ").append(column.getCollation().getName()); //$NON-NLS-1$
        }
    };

    private final ColumnModifier<MySQLTableColumn> MySQLDefaultModifier = (monitor, column, sql, command) -> {
        // MariaDB reports the default NULL for a column that may be NULL and has no other, and refuses it for one that is NOT
        // NULL. MySQL reports nothing
        if (column.isRequired() && column.getDataSource().isMariaDBServer() &&
            SQLConstants.NULL_VALUE.equalsIgnoreCase(column.getDefaultValue())
        ) {
            return;
        }
        DefaultModifier.appendModifier(monitor, column, sql, command);
    };

	private final ColumnModifier<MySQLTableColumn> ExtraInfoModifier = (monitor, column, sql, command) -> {
        String extraInfo = column.getExtraInfo();
        if (!CommonUtils.isEmpty(extraInfo)) {
            if (extraInfo.contains(MySQLConstants.EXTRA_INFO_DEFAULT_GENERATED)) {
                // remove "DEFAULT_GENERATED" See #13577
                extraInfo = extraInfo.replaceAll(MySQLConstants.EXTRA_INFO_DEFAULT_GENERATED,"");
            }
            if (column.isGeneratedAlways()) {
                // Without an expression the server refuses the statement. Left out, it would make a STORED column a plain one
                sql.append(" GENERATED ALWAYS AS (").append(CommonUtils.notEmpty(column.getGenExpression())).append(")"); //$NON-NLS-1$ //$NON-NLS-2$
                // Other attributes follow the kind: "VIRTUAL GENERATED INVISIBLE" (MySQL), "STORED GENERATED, INVISIBLE" (MariaDB)
                sql.append(" ").append(GENERATED_KIND.matcher(extraInfo).replaceFirst("$1")); //$NON-NLS-1$ //$NON-NLS-2$
            }
//             else if (MySQLConstants.EXTRA_INFO_DEFAULT_GENERATED.equals(extraInfo)) {
//                // Do not add "DEFAULT_GENERATED" to the statement. It caused MySQLSyntaxErrorException. See #10797
//            }
            else {
                // MariaDB lists the attributes with commas, "on update current_timestamp(), INVISIBLE", and takes them without
                sql.append(" ").append(extraInfo.replace(",", "")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
        }
    };


    private static boolean takesCharset(@NotNull MySQLTableColumn column) {
        return column.getDataKind() == DBPDataKind.STRING && !TYPE_WITHOUT_CHARSET.matcher(column.getFullTypeName()).matches();
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MySQLTableColumn> getObjectsCache(MySQLTableColumn object)
    {
        return object.getParentObject().getContainer().getTableCache().getChildrenCache(object.getParentObject());
    }

    @NotNull
    protected ColumnModifier[] getSupportedModifiers(MySQLTableColumn column, Map<String, Object> options)
    {
        if (column.isGeneratedAlways()) {
            // MariaDB takes neither NULL nor NOT NULL for it, and no server a default. A default or NOT NULL the user set is
            // written all the same: the server refuses it, and left out it would look saved
            return new ColumnModifier[] {
                MySQLDataTypeModifier, CharsetModifier, CollationModifier, DefaultModifier, ExtraInfoModifier,
                column.getDataSource().isMariaDBServer() ? NotNullModifier : NullNotNullModifier
            };
        }
        return new ColumnModifier[] {
            MySQLDataTypeModifier, CharsetModifier, CollationModifier, MySQLDefaultModifier, ExtraInfoModifier, NullNotNullModifier
        };
    }

    @Override
    protected long getDDLFeatures(MySQLTableColumn object) {
        long features = 0;
        if (object.getDataSource().supportsAlterTableAddColumn()) {
            features |= FEATURE_ALTER_TABLE_ADD_COLUMN;
        }
        return features;
    }

    @Override
    public StringBuilder getNestedDeclaration(@NotNull DBRProgressMonitor monitor, @NotNull MySQLTableBase owner, @NotNull DBECommandAbstract<MySQLTableColumn> command, @NotNull Map<String, Object> options)
    {
        StringBuilder decl = super.getNestedDeclaration(monitor, owner, command, options);
        final MySQLTableColumn column = command.getObject();
        if (column.isAutoGenerated() &&
            (CommonUtils.isEmpty(column.getExtraInfo()) || !column.getExtraInfo().toLowerCase(Locale.ENGLISH).contains(MySQLConstants.EXTRA_AUTO_INCREMENT)))
        {
            decl.append(" AUTO_INCREMENT"); //$NON-NLS-1$
        }
        try {
            Collection<? extends DBSTableConstraint> constraints = command.getObject().getParentObject().getConstraints(monitor);
            if (options.get(DBPScriptObject.OPTION_COMPOSITE_OBJECT) == null &&
                constraints != null && constraints.stream().anyMatch(c -> c instanceof  MySQLTableConstraint tc &&
                MySQLConstraintManager.tryGetColumnOfPrimaryKeyConstraintForAutoincrementColumn(monitor, tc) == column)
            ) {
                decl.append(" PRIMARY KEY");
            }
        } catch (DBException ex) {
            log.error(ex);
        }
        if (!CommonUtils.isEmpty(column.getComment())) {
            decl.append(" COMMENT ").append(SQLUtils.quoteString(column, column.getComment())); //$NON-NLS-1$
        }
        if (!column.isPersisted() && column.getNewCheckCondition() != null) {
            // The statements that change a column add the clause themselves (getCheckClause)
            decl.append(MySQLColumnCheck.getClause(column.getNewCheckCondition()));
        }
        return decl;
    }

    @Override
    protected MySQLTableColumn createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        MySQLTable table = (MySQLTable) container;

        MySQLTableColumn column;
        if (copyFrom instanceof DBSEntityAttribute) {
            column = new MySQLTableColumn(monitor, table, (DBSEntityAttribute)copyFrom);
        } else {
            column = new MySQLTableColumn(table);
            DBSDataType columnType = findBestDataType(table, "varchar"); //$NON-NLS-1$
            column.setName(getNewColumnName(monitor, context, table));
            final String typeName = columnType == null ? "integer" : columnType.getName().toLowerCase();
            column.setTypeName(typeName); //$NON-NLS-1$
            column.setMaxLength(columnType != null && columnType.getDataKind() == DBPDataKind.STRING ? 100 : 0);
            column.setValueType(columnType == null ? Types.INTEGER : columnType.getTypeID());
            column.setOrdinalPosition(table.getCachedAttributes().size() + 1);
            if (columnType != null && columnType.getDataKind() == DBPDataKind.STRING) {
                column.setFullTypeName(typeName + "(" + column.getMaxLength() + ")");
            } else {
                column.setFullTypeName(typeName);
            }
        }
        return column;
    }

    /**
     * Refuses to write an expression the server keeps with a backslash for a session whose sql_mode has
     * NO_BACKSLASH_ESCAPES. The servers keep the expression with backslash escapes and read them in the mode of the
     * session, so the statement would run and change the values. No other spelling helps: MySQL turns X'5C' into the same
     * text, and MariaDB does not keep it.
     */
    static void checkBackslashEscapes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull MySQLTableColumn column
    ) throws DBException {
        String expression = column.getGenExpression();
        if (column.isGeneratedAlways() && expression != null && BACKSLASH.matcher(expression).find()) {
            requireBackslashEscapes(monitor, executionContext, "The expression of the generated column " + column.getName(), "the values");
        }
    }

    private static void requireBackslashEscapes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull String owner,
        @NotNull String changed
    ) throws DBException {
        String mode;
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Read sql_mode")) {
            mode = JDBCUtils.queryString(session, "SELECT @@sql_mode"); //$NON-NLS-1$
        } catch (SQLException e) {
            throw new DBDatabaseException(e, executionContext.getDataSource());
        }
        if (mode != null && mode.contains("NO_BACKSLASH_ESCAPES")) { //$NON-NLS-1$
            throw new DBException(owner + " has a backslash or a control "
                + "character, and the sql_mode of this session has NO_BACKSLASH_ESCAPES. The server would read the expression "
                + "differently and change " + changed + ". Remove NO_BACKSLASH_ESCAPES from the sql_mode and try again.");
        }
    }

    /**
     * Looks for a value of an ENUM or SET that the server would store as another one, without an error.
     *
     * @param tableName      the name of the table on the server
     * @param charsetChanged for a column that takes the character set of its table: whether the statement runs after the one that
     *                       gives the table the character set of the model. Null if that isn't known, as for a script: then a
     *                       value has to be lost with both character sets
     * @return null also if the server couldn't be asked
     */
    @Nullable
    static DBException findLostLabel(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull MySQLTableColumn column,
        @NotNull String tableName,
        @Nullable Boolean charsetChanged
    ) {
        String type = column.getFullTypeName();
        if (!MySQLLostLabel.isLabeled(type)) {
            return null;
        }
        String charset = MySQLLostLabel.getNamedCharset(type);
        if (charset == null && takesCharset(column) && column.getCharset() != null) {
            charset = column.getCharset().getName();
        }
        // The character set of a table is read only for a value that can be lost
        if (charset == null ? MySQLLostLabel.isAscii(type) : !MySQLLostLabel.canLose(type, charset)) {
            return null;
        }
        MySQLLostLabel lost;
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Check the values of the type")) {
            if (charset != null) {
                lost = MySQLLostLabel.find(session, type, charset);
            } else {
                MySQLTableBase table = column.getTable();
                boolean stored = table.isPersisted() && !Boolean.TRUE.equals(charsetChanged);
                lost = stored ? findLostLabel(session, type, readTableCharset(session, table, tableName)) : null;
                if (!stored || lost != null && charsetChanged == null) {
                    lost = findLostLabel(session, type, getTableCharset(monitor, table));
                }
            }
        } catch (DBCException | SQLException e) {
            log.debug("Can't check the values of column " + column.getName(), e);
            return null;
        }
        return lost == null ? null : new DBException(NLS.bind(
            MySQLMessages.column_label_lost, new Object[] {column.getName(), lost.charset(), lost.value(), lost.stored()}));
    }

    @Nullable
    private static MySQLLostLabel findLostLabel(@NotNull JDBCSession session, @NotNull String type, @Nullable String charset) throws SQLException {
        return charset == null ? null : MySQLLostLabel.find(session, type, charset);
    }

    /**
     * The character set that the table has on the server. Not read from information_schema: with manual commit that leaves a
     * transaction open on MySQL 8, and the user's next queries would not see what others commit.
     */
    @Nullable
    private static String readTableCharset(@NotNull JDBCSession session, @NotNull MySQLTableBase table, @NotNull String tableName) throws SQLException {
        String sql = "SHOW CREATE TABLE " + DBUtils.getQuotedIdentifier(table.getContainer()) //$NON-NLS-1$
            + "." + DBUtils.getQuotedIdentifier(table.getDataSource(), tableName); //$NON-NLS-1$
        try (JDBCPreparedStatement statement = session.prepareStatement(sql); JDBCResultSet row = statement.executeQuery()) {
            String ddl = row.next() ? row.getString(2) : null;
            Matcher options = ddl == null ? null : TABLE_CHARSET.matcher(ddl);
            return options != null && options.find() ? options.group(1) : null;
        }
    }

    /**
     * The character set that the table has in the model, or takes from its database.
     */
    @Nullable
    private static String getTableCharset(@NotNull DBRProgressMonitor monitor, @NotNull MySQLTableBase table) throws DBCException {
        MySQLCharset charset = null;
        if (table instanceof MySQLTable mySQLTable) {
            MySQLTable.AdditionalInfo info = mySQLTable.getAdditionalInfo(monitor);
            charset = info.getCollation() != null ? info.getCollation().getCharset() : info.getCharset();
        }
        if (charset == null) {
            charset = table.getContainer().getAdditionalInfo(monitor).getDefaultCharset();
        }
        return charset == null ? null : charset.getName();
    }

    /**
     * The refusal of a statement that would lose a value of the column's ENUM or SET, to be written in its place.
     */
    @Nullable
    static DBEPersistAction makeLostLabelRefusal(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull MySQLTableColumn column
    ) {
        DBException lost = findLostLabel(monitor, executionContext, column, column.getTable().getName(), null);
        return lost == null ? null : makeRefusal(column, lost);
    }

    private static void checkLabels(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBECommand<MySQLTableColumn> command,
        @NotNull List<DBECommand<?>> commands
    ) throws DBException {
        MySQLTableColumn column = command.getObject();
        MySQLTableBase table = column.getTable();
        String tableName = table.getName();
        boolean charsetChanged = false;
        boolean before = true;
        for (DBECommand<?> other : commands) {
            before &= other != command;
            if (other instanceof DBECommandDeleteObject<?> && (other.getObject() == column || other.getObject() == table)) {
                return;
            }
            if (other.getObject() != table) {
                continue;
            }
            if (other instanceof SQLObjectEditor<?, ?>.ObjectRenameCommand rename) {
                tableName = rename.getOldName();
            } else if (before && other instanceof DBECommandComposite<?, ?> change) {
                charsetChanged |= change.hasProperty("charset") || change.hasProperty("collation"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        DBException lost = findLostLabel(monitor, executionContext, column, tableName, charsetChanged);
        if (lost != null) {
            throw lost;
        }
    }

    /**
     * Asks the server once per column for a value that the new definition can't hold, and for a CHECK that can't be repeated.
     */
    @Override
    public void checkBeforeSave(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBECommand<MySQLTableColumn> command,
        @NotNull List<DBECommand<?>> commands
    ) throws DBException {
        checkLabels(monitor, executionContext, command, commands);
        MySQLTableColumn column = command.getObject();
        MySQLTableBase table = column.getTable();
        if (!column.isPersisted() || !table.isPersisted() || !(table instanceof MySQLTable) || !MySQLNarrowedColumn.isSupported(column)) {
            return;
        }
        String tableName = table.getName();
        String columnName = column.getName();
        String newName = null;
        boolean asked = false;
        for (DBECommand<?> other : commands) {
            if (other.getObject() != column && other.getObject() != table) {
                continue;
            }
            if (other instanceof DBECommandDeleteObject<?>) {
                return;
            }
            // The rename of the same save has changed the model already, but not the server
            if (other instanceof SQLObjectEditor<?, ?>.ObjectRenameCommand rename) {
                if (other.getObject() == column) {
                    columnName = rename.getOldName();
                    newName = rename.getNewName();
                } else {
                    tableName = rename.getOldName();
                }
            }
            if (other == command) {
                asked = true;
            } else if (!asked && other.getObject() == column) {
                return;
            }
        }
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Check the values of the column")) {
            MySQLNarrowedColumn narrowed = MySQLNarrowedColumn.read(session, column, tableName, columnName, getTypeText(monitor, column));
            if (narrowed != null) {
                narrowed.checkRows(session);
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, executionContext.getDataSource());
        }
        if (newName != null && !isRenameColumnSupported(column)) {
            getRenamedCheckClause(monitor, executionContext, column, tableName, columnName, newName);
        } else if (!(command instanceof SQLObjectEditor<?, ?>.ObjectRenameCommand)) {
            readCheck(monitor, executionContext, column, tableName, columnName);
        }
    }

    // MySQL 8 has it too, but refuses to rename a column in a CHECK either way
    private static boolean isRenameColumnSupported(@NotNull MySQLTableColumn column) {
        return column.getDataSource().isMariaDBServer() && column.getDataSource().isServerVersionAtLeast(10, 5);
    }

    /**
     * The CHECK of a MariaDB column, which the statement that changes the column has to repeat.
     *
     * @param tableName  the name of the table on the server
     * @param columnName the name of the column on the server
     * @return null if there is nothing to repeat
     * @throws DBException the statement might drop a CHECK, or change it
     */
    @Nullable
    private static MySQLColumnCheck readCheck(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull MySQLTableColumn column,
        @NotNull String tableName,
        @NotNull String columnName
    ) throws DBException {
        // Before 10.2 the server reads a CHECK and forgets it
        if (!column.isPersisted() || !column.getDataSource().isMariaDBServer() || !column.getDataSource().isServerVersionAtLeast(10, 2)) {
            return null;
        }
        MySQLColumnCheck check;
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Read the CHECK of the column")) {
            check = MySQLColumnCheck.read(session, column.getTable().getContainer().getName(), tableName, columnName);
        } catch (SQLException e) {
            throw new DBException(NLS.bind(MySQLMessages.column_check_unread, columnName, e.getMessage()), e);
        }
        if (check == null) {
            if (column.isAutoGenerated()) {
                // A script makes the column first and numbers it last. The server allows no CHECK on such a column
                return null;
            }
            throw new DBException(NLS.bind(MySQLMessages.column_check_unread, columnName, MySQLMessages.column_check_no_column));
        }
        if (check.getClause().indexOf('\\') >= 0) {
            requireBackslashEscapes(monitor, executionContext, "The CHECK of the column " + columnName, "the rule");
        }
        return check;
    }

    @NotNull
    private static String getCheckClause(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull MySQLTableColumn column
    ) throws DBException {
        String condition = column.getNewCheckCondition();
        if (condition != null) {
            if (condition.indexOf('\\') >= 0) {
                requireBackslashEscapes(monitor, executionContext, "The CHECK of the column " + column.getName(), "the rule");
            }
            return MySQLColumnCheck.getClause(condition);
        }
        MySQLColumnCheck check = readCheck(monitor, executionContext, column, column.getTable().getName(), column.getName());
        return check == null ? "" : check.getClause(); //$NON-NLS-1$
    }

    @NotNull
    private static String getRenamedCheckClause(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull MySQLTableColumn column,
        @NotNull String tableName,
        @NotNull String oldName,
        @NotNull String newName
    ) throws DBException {
        // The model has the new name already, or the one on the server. That is not the old name for columns that take each
        // other's names: their statements are made before the first one runs, and one of them renames a temporary name
        String serverName = column.getName().equals(newName) ? oldName : column.getName();
        MySQLColumnCheck check = readCheck(monitor, executionContext, column, tableName, serverName);
        if (check == null) {
            return ""; //$NON-NLS-1$
        }
        if (check.isOtherColumnUsed(serverName) && column.getTable().getCachedAttributes().stream()
            .anyMatch(c -> c != column && c.getName().equalsIgnoreCase(newName))
        ) {
            throw new DBException("The CHECK of the column " + serverName + " reads another column, and the names of the columns are "
                + "exchanged. Rename them one after the other.");
        }
        return check.rename(serverName, newName).getClause();
    }

    /**
     * In place of a statement that would lose a part of the column: a comment in a script, an error in a save.
     */
    @NotNull
    private static DBEPersistAction makeRefusal(@NotNull MySQLTableColumn column, @NotNull DBException reason) {
        String comment = SQLDatabasePersistActionComment.makeReadErrorComment(column.getDataSource(), null, reason).getScript();
        return new SQLDatabasePersistAction("Change column", comment) { //$NON-NLS-1$
            @Override
            public void beforeExecute(@NotNull DBCSession session) throws DBCException {
                throw new DBCException(reason.getMessage(), reason);
            }
        };
    }

    @NotNull
    private String getTypeText(@NotNull DBRProgressMonitor monitor, @NotNull MySQLTableColumn column) {
        StringBuilder type = new StringBuilder();
        MySQLDataTypeModifier.appendModifier(monitor, column, type, null);
        return type.toString();
    }

    /**
     * For a script, which can run in any session: the save itself checks the rows ({@link #checkBeforeSave}).
     *
     * @param columnName the name the server has for the column when the statement runs
     * @param redefined  whether the statement is there for a change that can lose values. It counts for a column that isn't
     *                   found by its name: a statement before this one in the script may give it the name
     */
    private void addNarrowingComment(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull MySQLTableColumn column,
        @NotNull String columnName,
        boolean redefined
    ) {
        if (column.isGeneratedAlways()) {
            return;
        }
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Read the type of the column")) {
            MySQLNarrowedColumn narrowed = MySQLNarrowedColumn.read(
                session, column, column.getTable().getName(), columnName, getTypeText(monitor, column));
            if (narrowed == null ? !redefined : !narrowed.isNarrower()) {
                return;
            }
        } catch (Exception e) {
            log.debug("Can't read the type of column " + columnName, e);
        }
        actions.add(new SQLDatabasePersistActionComment(
            column.getDataSource(), NLS.bind(MySQLMessages.narrowed_column_comment, column.getName())));
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        checkBackslashEscapes(monitor, executionContext, command.getObject());
        DBEPersistAction refusal = makeLostLabelRefusal(monitor, executionContext, command.getObject());
        if (refusal != null) {
            actions.add(refusal);
            return;
        }
        super.addObjectCreateActions(monitor, executionContext, actions, command, options);
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException
    {
        final MySQLTableColumn column = command.getObject();
        checkBackslashEscapes(monitor, executionContext, column);
        DBEPersistAction refusal = makeLostLabelRefusal(monitor, executionContext, column);
        if (refusal != null) {
            actionList.add(refusal);
            return;
        }
        String check;
        try {
            check = getCheckClause(monitor, executionContext, column);
        } catch (DBException e) {
            actionList.add(makeRefusal(column, e));
            return;
        }
        if (!check.isEmpty() && command.hasProperty(PROP_CHECK_CONDITION)) {
            // Else the server takes the CHECK without a look at the rows
            check += ", ALGORITHM=COPY"; //$NON-NLS-1$
        }
        addNarrowingComment(monitor, executionContext, actionList, column, column.getName(),
            REDEFINING_PROPERTIES.stream().anyMatch(command::hasProperty));

        actionList.add(
            new SQLDatabasePersistAction(
                "Modify column",
                "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " MODIFY COLUMN " + getNestedDeclaration(monitor, column.getTable(), command, options) + check)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull MySQLTableColumn object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) throws DBException
    {
        final MySQLTableColumn column = command.getObject();
        if (isRenameColumnSupported(column)) {
            // CHANGE defines the column anew, and its CHECK with it. This leaves both to the server, which also puts the new
            // name into the CHECK
            actions.add(
                new SQLDatabasePersistAction(
                    "Rename column",
                    "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " RENAME COLUMN " + //$NON-NLS-1$ //$NON-NLS-2$
                        column.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName()) + " TO " + //$NON-NLS-1$
                        DBUtils.getQuotedIdentifier(column.getDataSource(), command.getNewName())));
            return;
        }
        checkBackslashEscapes(monitor, executionContext, column);
        // CHANGE defines the column as the model has it, with a new type of the same save too
        DBEPersistAction refusal = makeLostLabelRefusal(monitor, executionContext, column);
        if (refusal != null) {
            actions.add(refusal);
            return;
        }
        String check;
        try {
            check = getRenamedCheckClause(
                monitor, executionContext, column, column.getTable().getName(), command.getOldName(), command.getNewName());
        } catch (DBException e) {
            actions.add(makeRefusal(column, e));
            return;
        }
        addNarrowingComment(monitor, executionContext, actions, column, command.getOldName(), false);

        actions.add(
            new SQLDatabasePersistAction(
                "Rename column",
                "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " CHANGE " +
                    column.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName()) + " " +
                    getNestedDeclaration(monitor, column.getTable(), command, options) + check));
    }

    @Override
    protected void addObjectReorderActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectReorderCommand command, @NotNull Map<String, Object> options) throws DBException {
        final MySQLTableColumn column = command.getObject();
        checkBackslashEscapes(monitor, executionContext, column);
        DBEPersistAction refusal = makeLostLabelRefusal(monitor, executionContext, column);
        if (refusal != null) {
            actions.add(refusal);
            return;
        }
        // The column follows the one before it in the siblings: the caller (Object Explorer) gives them in their order after
        // this move. Its context is atomic, so the model's positions change only after the save, and a move of several columns
        // is one command per column, each given the order the ones before it leave.
        List<? extends DBPOrderedObject> siblings = command.getSiblings();
        int index = siblings.indexOf(column);
        if (index < 0) {
            log.error("Column " + column.getName() + " is not among the reordered columns");
            return;
        }
        String check;
        try {
            check = getCheckClause(monitor, executionContext, column);
        } catch (DBException e) {
            actions.add(makeRefusal(column, e));
            return;
        }
        String order = index == 0 ? "FIRST" : "AFTER " + DBUtils.getQuotedIdentifier((DBSObject) siblings.get(index - 1));
        actions.add(
            new SQLDatabasePersistAction(
                "Reorder column",
                "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " CHANGE " +
                    DBUtils.getQuotedIdentifier(command.getObject()) + " " +
                    getNestedDeclaration(monitor, column.getTable(), command, options) + check + " " + order));
    }

    ///////////////////////////////////////////////
    // Reorder

    @Override
    public int getMinimumOrdinalPosition(@NotNull MySQLTableColumn object) {
        return 1;
    }

    @Override
    public int getMaximumOrdinalPosition(@NotNull MySQLTableColumn object) {
        return object.getTable().getCachedAttributes().size();
    }

    @Override
    public void setObjectOrdinalPosition(@NotNull DBECommandContext commandContext, @NotNull MySQLTableColumn object, @NotNull List<MySQLTableColumn> siblingObjects, int newPosition) throws DBException {
        processObjectReorder(commandContext, object, siblingObjects, newPosition);
    }
}
