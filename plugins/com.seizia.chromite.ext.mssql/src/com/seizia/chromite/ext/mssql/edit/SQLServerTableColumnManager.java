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
package com.seizia.chromite.ext.mssql.edit;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerMessages;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.*;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableColumnManager;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * SQLServer table column manager
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: 문자형이 아닌 열에는 COLLATE를 붙이지 않음. 형식을 varchar에서 int로 바꾸면 읽어 온 정렬 규칙이 열에 남아
 *   {@code ALTER COLUMN … int COLLATE …}(오류 447)가 만들어졌다 (docs/chromite/swing-followup-fixes.md "SQL Server 열 정렬 규칙")
 * - 2026-11-08 Chromite: 기본값 제약 조건이 있는 열의 형식·NULL 허용을 바꾸면 제약 조건을 먼저 지우고 ALTER COLUMN 뒤에 다시 만든다.
 *   제약 조건이 남아 있으면 ALTER COLUMN이 실패했다(오류 5074, 4922) (docs/chromite/schema-compare.md "SQL Server 기본값 제약 조건")
 * - 2026-11-08 Chromite: 다시 만드는 기본값 제약 조건에 원래 이름을 붙임(이름이 시스템 이름 DF__…로 바뀌었다). sp_rename의 새 열 이름을
 *   대괄호 없는 문자열로 넘김(대괄호가 이름의 일부가 되었다) (docs/chromite/swing-table-designer.md "저장된 열 이름 바꾸기")
 * - 2026-12-11 Chromite: IDENTITY의 시작값·증가값을 읽거나 정한 그대로 씀. 0 이하를 1로 바꿔 {@code IDENTITY(0,1)}·{@code IDENTITY(100,-1)}이
 *   DDL 보기와 Schema Compare 스크립트에서 {@code IDENTITY(1,1)}·{@code IDENTITY(100,1)}이 되었다 (앱 변경 #281,
 *   docs/chromite/schema-compare.md "SQL Server IDENTITY 시작값·증가값")
 * - 2026-12-20 Chromite: IDENTITY의 시작값·증가값을 읽지 못하면 열 선언이 오류로 멈춤("Can't read the identity of …"). 오류를 로그에만
 *   남기고 IDENTITY 없는 열을 써서 테이블 DDL이 빠진 것 없이 보였다 (결함 516, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-20 Chromite: 사용자 정의 형식(별칭·CLR 형식)의 열에는 COLLATE를 붙이지 않음. 문자형 별칭 형식의 열이 기본 형식대로 COLLATE를 받아
 *   452로 실패했다 (결함 539, docs/chromite/model-fixes.md "SQL Server 사용자 정의 형식 열")
 * - 2026-12-20 Chromite: 열 설명 문장을 {@code SQLServerUtils.getCommentStatement}로 만듦(글은 같음). 테이블 DDL의 설명도 그 문장을 쓴다
 *   (결함 574, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 저장된 열의 DDL이 이름을 가진 기본값 제약 조건을 {@code CONSTRAINT 이름 DEFAULT …}로 씀({@link #isDefaultConstraintNamedInDDL}).
 *   이름 없이 써서 실행한 DB에서는 서버가 지은 이름이 되었고, 제약 조건의 설명을 붙일 곳이 없었다 (결함 589,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-28 Chromite: sp_rename의 새 이름을 대괄호로 싸서 치면 벗겨서 넘김. 대괄호까지 이름이 되어 모델의 이름과 달랐다 (작업 869,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-28 Chromite: IDENTITY 열의 ALTER COLUMN에 IDENTITY를 쓰지 않음. 서버가 문법 오류로 거절했다 (작업 1040,
 *   docs/chromite/schema-compare.md "인덱스가 있는 열 바꾸기")
 * - 2026-12-28 Chromite: ALTER COLUMN에 열의 SPARSE, MASKED, XML 스키마 컬렉션을 다시 씀({@link #XmlSchemaModifier}, {@link #AttributesModifier}).
 *   쓰지 않으면 서버가 말없이 지워서 가린 값이 보였다. 읽지 못하면 문장을 만들지 않는다 (작업 1072, docs/chromite/schema-compare.md
 *   "SQL Server 열이 지키는 성질")
 * - 2026-12-29 Chromite: CREATE TABLE, ADD, DDL 보기에도 SPARSE, MASKED, XML 스키마 컬렉션, ROWGUIDCOL, COLUMN_SET을 씀. 말없이 빠져서 새 테이블의
 *   값이 가려지지 않았다. SPARSE, MASKED, ROWGUIDCOL만 바꾸는 문장도 만든다 (작업 1076, docs/chromite/mssql-schema-ddl.md "열의 성질")
 * - 2026-12-29 Chromite: 시스템 버전 관리 테이블의 기간 열을 {@code GENERATED ALWAYS AS ROW START|END [HIDDEN]}으로 씀 (작업 1212,
 *   docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 저장하지 않는 계산 열에 NOT NULL을 쓰지 않고(8183), 있는 계산 열을 바꾸는 문장은 서버가 거절하므로(4928) 만들지 않음 (작업 853,
 *   docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-29 ALTER COLUMN이 DEFAULT 제약 조건을 둔 채 되면 지우지 않고, 지워야 하면 스크립트에서는 실패할 때 되돌리는 한 문장으로 씀
 *   ({@link #addWithDefaultKept}). ALTER COLUMN이 실패하면 기본값이 사라졌다 (작업 1074, docs/chromite/schema-compare.md
 *   "SQL Server 기본값 제약 조건")
 * - 2026-12-30 서버가 보여 주지 않는 기본값은 주석으로 알리고, 그 식이 있어야 하는 ALTER COLUMN은 만들지 않음. 식을 볼 수 없는 계산 열은 보통 열이 되지 않게
 *   식의 자리에 주석을 씀({@link #ComputedModifier}) (작업 1368, docs/chromite/schema-compare.md "SQL Server의 숨은 기본값과 식")
 * - 2027-01-02 새 열이 소수 자릿수 없이 시작함. 0으로 시작해서 datetime2·time·datetimeoffset이 {@code (0)}이 되어 소수 초를 잃었다 (작업 1476,
 *   docs/chromite/swing-table-designer.md "SQL Server 새 열의 소수 초")
 */
public class SQLServerTableColumnManager extends SQLTableColumnManager<SQLServerTableColumn, SQLServerTableBase> implements DBEStructEditor<SQLServerTableColumn>, DBEObjectRenamer<SQLServerTableColumn> {

    // What can't be read, in the error that stops the declaration (SQLObjectEditor.ColumnsReadException)
    private static final String IDENTITY = "identity"; //$NON-NLS-1$
    private static final String ATTRIBUTES = "SPARSE, MASKED, ENCRYPTED and XML schema attributes"; //$NON-NLS-1$

    // The column's properties
    private static final String SPARSE = "sparse"; //$NON-NLS-1$
    private static final String ROW_GUID_COL = "rowGuidCol"; //$NON-NLS-1$
    private static final String MASKING_FUNCTION = "maskingFunction"; //$NON-NLS-1$
    private static final String XML_SCHEMA = "xmlSchema"; //$NON-NLS-1$
    // The only mask that every type takes
    private static final String MASK_OF_ANY_TYPE = "default()"; //$NON-NLS-1$

    protected final ColumnModifier<SQLServerTableColumn> IdentityModifier = (monitor, column, sql, command) -> {
        // ALTER COLUMN takes no IDENTITY: the column keeps its own. One set on a saved column is written, so that the server refuses it
        if (column.isIdentity() && !column.isTimestamp() && !(command instanceof SQLObjectEditor.ObjectChangeCommand change && !change.hasProperty(IDENTITY))) {
            try {
                // As read or set: a seed of 0 and a negative increment are valid (a new column starts with 1, 1)
                SQLServerTableColumn.IdentityInfo identityInfo = column.getIdentityInfo(monitor);
                sql.append(" IDENTITY(").append(identityInfo.getSeedValue()).append(",").append(identityInfo.getIncrementValue()).append(")");
            } catch (DBCException e) {
                // Without it the column would look complete as a plain column: the declaration stops instead, as for a key's columns
                throw SQLObjectEditor.ColumnsReadException.carry(IDENTITY, column, e);
            }
        }
    };

    protected final ColumnModifier<SQLServerTableColumn> CollateModifier = (monitor, column, sql, command) -> {
        String collationName = column.getCollationName();
        if (!CommonUtils.isEmpty(collationName) && isCollatableType(column)) {
            sql.append(" COLLATE ").append(collationName); //$NON-NLS-1$
        }
    };

    /**
     * The XML schema collection, which belongs to the type: {@code xml(DOCUMENT [dbo].[orders])}.
     */
    protected final ColumnModifier<SQLServerTableColumn> XmlSchemaModifier = (monitor, column, sql, command) -> {
        if (!column.isColumnSet() && SQLServerConstants.TYPE_XML.equalsIgnoreCase(column.getTypeName())) {
            String xmlSchema = command instanceof SQLObjectEditor.ObjectChangeCommand change && !change.hasProperty(XML_SCHEMA) && column.isPersisted()
                ? readRepeatedAttributes(monitor, column).xmlSchema()
                : getAttribute(column, () -> column.isXmlSchemaUnread(monitor) ? null : column.getXmlSchema(monitor));
            if (xmlSchema != null) {
                sql.append("(").append(xmlSchema).append(")"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
    };

    /**
     * FILESTREAM, COLUMN_SET, SPARSE, the data mask and the encryption. Between COLLATE and what follows here, in this order, or it is
     * a syntax error. ALTER COLUMN of a saved column removes the last three when they aren't written (the encryption where the
     * server can decrypt, else it fails), so it has them as they are on the server.
     */
    protected final ColumnModifier<SQLServerTableColumn> AttributesModifier = (monitor, column, sql, command) -> {
        boolean sparse;
        String maskingFunction;
        String encryption;
        if (column.isPersisted() && command instanceof SQLObjectEditor.ObjectChangeCommand change) {
            SQLServerTableColumn.RepeatedAttributes attributes = readRepeatedAttributes(monitor, column);
            sparse = attributes.sparse();
            maskingFunction = change.hasProperty(MASKING_FUNCTION)
                ? getAttribute(column, () -> column.getMaskingFunction(monitor)) : attributes.maskingFunction();
            encryption = attributes.encryption();
        } else {
            if (column.isFilestream()) {
                sql.append(" FILESTREAM"); //$NON-NLS-1$
            }
            if (column.isColumnSet()) {
                sql.append(" COLUMN_SET FOR ALL_SPARSE_COLUMNS"); //$NON-NLS-1$
            }
            sparse = column.isSparse() && column.isCopiedType();
            maskingFunction = getAttribute(column, () -> column.getMaskingFunction(monitor));
            if (maskingFunction != null && !column.isCopiedType()) {
                maskingFunction = MASK_OF_ANY_TYPE;
            }
            encryption = getAttribute(column, () -> column.getEncryption(monitor));
        }
        if (sparse) {
            sql.append(" SPARSE"); //$NON-NLS-1$
        }
        if (maskingFunction != null) {
            appendMask(sql, maskingFunction);
        }
        if (encryption != null) {
            sql.append(" ").append(encryption); //$NON-NLS-1$
        }
    };

    /**
     * ALTER COLUMN takes no ROWGUIDCOL among the others.
     */
    protected final ColumnModifier<SQLServerTableColumn> RowGuidColModifier = (monitor, column, sql, command) -> {
        if (!(command instanceof SQLObjectEditor.ObjectChangeCommand) && column.isRowGuidCol() && column.isCopiedType()) {
            sql.append(" ROWGUIDCOL"); //$NON-NLS-1$
        }
    };

    /**
     * The start or the end of a temporal table's period. No change of a column has it.
     */
    protected final ColumnModifier<SQLServerTableColumn> PeriodModifier = (monitor, column, sql, command) -> {
        String period = column.getPeriodClause();
        if (period != null && !(command instanceof SQLObjectEditor.ObjectChangeCommand)) {
            sql.append(" ").append(period); //$NON-NLS-1$
        }
    };

    private static void appendMask(@NotNull StringBuilder sql, @NotNull String maskingFunction) {
        // Its quotes are doubled already
        sql.append(" MASKED WITH (FUNCTION = '").append(maskingFunction).append("')"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private interface AttributeReader {
        @Nullable
        String read() throws DBException;
    }

    @Nullable
    private static String getAttribute(@NotNull SQLServerTableColumn column, @NotNull AttributeReader reader) {
        try {
            return reader.read();
        } catch (DBException e) {
            // Without it the column would look complete: the declaration stops
            throw SQLObjectEditor.ColumnsReadException.carry(ATTRIBUTES, column, e);
        }
    }

    @NotNull
    private static SQLServerTableColumn.RepeatedAttributes readRepeatedAttributes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTableColumn column
    ) {
        try {
            return column.readRepeatedAttributes(monitor);
        } catch (DBException e) {
            // The column would lose them: the statement is not made
            throw SQLObjectEditor.ColumnsReadException.carry(ATTRIBUTES, column, e);
        }
    }

    protected final ColumnModifier<SQLServerTableColumn> SQLServerDefaultModifier = (monitor, column, sql, command) -> {
        boolean ddlSource = false;
        if (command instanceof DBECommandWithOptions) {
            DBECommandWithOptions commandWithOptions = (DBECommandWithOptions)command;
            if (commandWithOptions.getOptions().containsKey(DBPScriptObject.OPTION_DDL_SOURCE)){
                ddlSource = true;
            }
        }
        if (!column.isPersisted() || ddlSource) {
            if (ddlSource && isDefaultConstraintNamedInDDL(column, ((DBECommandWithOptions) command).getOptions())) {
                sql.append(" CONSTRAINT ").append(column.getDataSource().getSQLDialect().getQuotedObjectName(column.getDefaultConstraintName())); //$NON-NLS-1$
            }
            DefaultModifier.appendModifier(monitor, column, sql, command);
        }
    };

    protected final ColumnModifier<SQLServerTableColumn> ComputedModifier = (monitor, column, sql, command) -> {
        final String definition = column.getComputedDefinition();
        if (CommonUtils.isNotEmpty(definition)) {
            sql.append(" AS ").append(definition);
        } else {
            // The server refuses the statement here. Without AS it would make an ordinary column
            sql.append(" AS /* the expression could not be read */"); //$NON-NLS-1$
        }
        if (column.isComputedPersisted()) {
            sql.append(" PERSISTED");
        }
    };

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        SQLServerExtendedProperty.class );

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Nullable
    @Override
    public Collection<? extends DBSObject> getChildObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTableColumn object,
        @NotNull Class<? extends DBSObject> childType
    ) {
        return null;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, SQLServerTableColumn> getObjectsCache(SQLServerTableColumn object)
    {
        return object.getParentObject().getContainer().getTableCache().getChildrenCache(object.getParentObject());
    }

    @NotNull
    protected ColumnModifier[] getSupportedModifiers(SQLServerTableColumn column, Map<String, Object> options)
    {
        if (column.isComputed()) {
            // The server takes NOT NULL only with PERSISTED, else the expression alone decides (8183)
            return column.isComputedPersisted() ? new ColumnModifier[]{ComputedModifier, NotNullModifier} : new ColumnModifier[]{ComputedModifier};
        }
        return new ColumnModifier[] {DataTypeModifier, XmlSchemaModifier, CollateModifier, AttributesModifier, IdentityModifier,
            RowGuidColModifier, PeriodModifier, SQLServerDefaultModifier, NullNotNullModifier};
    }

    @Override
    public boolean canEditObject(@NotNull SQLServerTableColumn object) {
        return !isTableType(object) && super.canEditObject(object);
    }

    @Override
    public boolean canDeleteObject(@NotNull SQLServerTableColumn object) {
        return !isTableType(object) && super.canDeleteObject(object);
    }

    /**
     * The collation read with the column stays when its type is changed (e.g. varchar to int in a table designer),
     * but SQL Server rejects COLLATE on non-character types (error 447) and on user-defined types (error 452): a column of
     * an alias type of a character type gets its collation from the server, although the catalog reports one for it.
     * An unknown type keeps the collation, as before.
     */
    private static boolean isCollatableType(@NotNull SQLServerTableColumn column) {
        if (!(column.getDataType() instanceof SQLServerDataType dataType)) {
            return true;
        }
        return !dataType.isUserType() && column.getTable().getDatabase().isCollatableType(dataType.getName());
    }

    /**
     * Whether a saved column's DDL (a DDL source) names its default constraint, {@code CONSTRAINT name DEFAULT …}: the
     * constraint keeps its name where the DDL runs, and its description can be added by that name. A name the server made up
     * ({@code DF__…}) is left out: where the DDL runs, the server makes up another one.
     */
    static boolean isDefaultConstraintNamedInDDL(@NotNull SQLServerTableColumn column, @NotNull Map<String, Object> options) {
        return column.isPersisted() && options.containsKey(DBPScriptObject.OPTION_DDL_SOURCE)
            && column.getDefaultConstraintName() != null && !column.isDefaultConstraintSystemNamed()
            && !CommonUtils.isEmpty(column.getDefaultValue());
    }

    private boolean isTableType(SQLServerTableColumn column) {
        return column.getTable() instanceof SQLServerTableType;
    }

    @Override
    protected SQLServerTableColumn createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        final SQLServerTableBase table = (SQLServerTableBase) container;
        final DBSDataType columnType = findBestDataType(table, "varchar"); //$NON-NLS-1$

        final SQLServerTableColumn column = new SQLServerTableColumn(table);
        // Not 0: datetime2, time and datetimeoffset would be written without fractions of a second
        column.setScale(null);
        column.setName(getNewColumnName(monitor, context, table));
        if (columnType instanceof SQLServerDataType dt) {
            column.setDataType(dt);
        }
        column.setTypeName(columnType == null ? "varchar" : columnType.getName()); //$NON-NLS-1$
        column.setMaxLength(columnType != null && columnType.getDataKind() == DBPDataKind.STRING ? 100 : 0);
        column.setValueType(columnType == null ? Types.VARCHAR : columnType.getTypeID());
        column.setOrdinalPosition(-1);
        if (options.get(OPTION_SOURCE_COLUMN) instanceof SQLServerTableColumn source) {
            // Only a table that is made like the source's gets a column set. A data transfer reads the sparse columns from
            // the set, and values such as a float lose digits on the way through its XML
            boolean likeSource = options.containsKey(SQLTableManager.OPTION_STORAGE_SOURCE);
            column.copyAttributes(monitor, source, likeSource || !table.isPersisted(), likeSource);
        }
        return column;
    }

    /**
     * Says what the declaration of a column doesn't have, unlike the column itself or the one it is made like: the encryption,
     * FILESTREAM, the XML schema collection, a default that the server doesn't show.
     */
    static void addLeftOutComments(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerTableColumn column
    ) throws DBException {
        String name = column.getTable().getName() + "." + column.getName(); //$NON-NLS-1$
        if (column.isEncryptionLeftOut()) {
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(), NLS.bind(SQLServerMessages.column_encryption_left_out, name)));
        }
        if (column.isFilestreamLeftOut()) {
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(), NLS.bind(SQLServerMessages.column_filestream_left_out, name)));
        }
        if (column.isDefaultHidden()) {
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(), NLS.bind(SQLServerMessages.column_default_unread, name)));
        }
        if (!SQLServerConstants.TYPE_XML.equalsIgnoreCase(column.getTypeName())) {
            return;
        }
        String missing = column.getMissingXmlSchema(monitor);
        if (missing != null) {
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(),
                NLS.bind(SQLServerMessages.column_xml_schema_missing, name, missing)));
        } else if (column.isXmlSchemaUnread(monitor)) {
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(), NLS.bind(SQLServerMessages.column_xml_schema_unread, name)));
        }
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        super.addObjectCreateActions(monitor, executionContext, actions, command, options);
        addLeftOutComments(monitor, actions, command.getObject());
        if (CommonUtils.isNotEmpty(command.getObject().getDescription())) {
            addColumnCommentAction(actions, command.getObject(), command.getObject().getDescription(), false);
        }
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        final SQLServerTableColumn column = command.getObject();
        int totalProps = command.getProperties().size();
        boolean hasComment = command.hasProperty(DBConstants.PROP_ID_DESCRIPTION);
        if (hasComment) totalProps--;
        boolean defaultChanged = column.isPersisted() && command.hasProperty("defaultValue");
        if (defaultChanged) {
            totalProps--;
        }
        // ALTER COLUMN has statements of its own for these. A mask goes along with another change
        boolean sparseChanged = command.hasProperty(SPARSE);
        boolean rowGuidColChanged = command.hasProperty(ROW_GUID_COL);
        boolean maskChanged = command.hasProperty(MASKING_FUNCTION);
        totalProps -= (sparseChanged ? 1 : 0) + (rowGuidColChanged ? 1 : 0) + (maskChanged ? 1 : 0);
        if ((totalProps > 0 || defaultChanged) && column.isPersisted() && column.isComputed()) {
            throw new DBException("SQL Server can't change the computed column " + column.getName()
                + ". Drop it and add it again with the new definition.");
        }
        DBEPersistAction alterAction = totalProps <= 0 ? null : new SQLDatabasePersistAction(
            "Modify column",
            "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + //$NON-NLS-1$
                " ALTER COLUMN " + getNestedDeclaration(monitor, column.getTable(), command, options)); //$NON-NLS-1$
        // ALTER COLUMN to another type fails while a DEFAULT constraint depends on the column (errors 5074 and 4922). Otherwise the
        // constraint stays: a failed ALTER COLUMN would leave the column without it
        boolean defaultInTheWay = alterAction != null && column.isPersisted() && column.getDefaultConstraintName() != null
            && column.isDefaultInTheWay(monitor);
        if (defaultInTheWay && !defaultChanged && column.isDefaultHidden()) {
            // It has to be dropped and made again
            throw new DBException("Can't change the column " + column.getName() + ": its default could not be read.");
        }
        if (alterAction != null && !defaultInTheWay) {
            actionList.add(alterAction);
        }
        if (defaultChanged || defaultInTheWay) {
            List<DBEPersistAction> actions = new ArrayList<>();
            // [Re]create default constraint. Classic MS-style pain in the ass
            addDropConstraintAction(actions, column);
            if (defaultInTheWay) {
                actions.add(alterAction);
            }
            String defaultValue = column.getDefaultValue();
            if (!CommonUtils.isEmpty(defaultValue)) {
                StringBuilder sql = new StringBuilder();
                sql.append("ALTER TABLE ").append(column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" ADD"); //$NON-NLS-1$ //$NON-NLS-2$
                String constraintName = column.getDefaultConstraintName();
                if (constraintName != null) {
                    // The re-created constraint keeps its name; without one SQL Server makes up DF__<table>__<column>__<hash>
                    sql.append(" CONSTRAINT ").append(column.getDataSource().getSQLDialect().getQuotedObjectName(constraintName)); //$NON-NLS-1$
                }
                DefaultModifier.appendModifier(monitor, column, sql, command);
                sql.append(" FOR ").append(DBUtils.getQuotedIdentifier(column)); //$NON-NLS-1$
                actions.add(new SQLDatabasePersistAction("Alter default value", sql.toString())); //$NON-NLS-1$
            }
            if (defaultInTheWay && CommonUtils.getOption(options, DBPScriptObject.OPTION_STATEMENTS_COMMIT)) {
                addWithDefaultKept(monitor, actionList, actions, column);
            } else {
                actionList.addAll(actions);
            }
        }
        String alterColumn = "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) //$NON-NLS-1$
            + " ALTER COLUMN " + DBUtils.getQuotedIdentifier(column); //$NON-NLS-1$
        if (maskChanged && totalProps <= 0) {
            String maskingFunction = column.getMaskingFunction(monitor);
            StringBuilder sql = new StringBuilder(alterColumn).append(maskingFunction == null ? " DROP MASKED" : " ADD"); //$NON-NLS-1$ //$NON-NLS-2$
            if (maskingFunction != null) {
                appendMask(sql, maskingFunction);
            }
            actionList.add(new SQLDatabasePersistAction("Modify column", sql.toString())); //$NON-NLS-1$
        }
        // After the default is dropped and NOT NULL is gone, which a sparse column can't have
        if (sparseChanged) {
            actionList.add(new SQLDatabasePersistAction("Modify column", alterColumn + (column.isSparse() ? " ADD" : " DROP") + " SPARSE")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        if (rowGuidColChanged) {
            actionList.add(new SQLDatabasePersistAction("Modify column", alterColumn + (column.isRowGuidCol() ? " ADD" : " DROP") + " ROWGUIDCOL")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        if (hasComment) {
            final String description = CommonUtils.toString(command.getProperty(DBConstants.PROP_ID_DESCRIPTION), null);
            boolean commentSet = SQLServerUtils.isCommentSet(
                monitor,
                column.getTable().getDatabase(),
                SQLServerObjectClass.OBJECT_OR_COLUMN,
                column.getTable().getObjectId(),
                column.getObjectId());
            if (!CommonUtils.isEmpty(description) || commentSet) {
                addColumnCommentAction(actionList, column, description, commentSet);
            }
        }
    }

    static void addColumnCommentAction(
        @NotNull List<DBEPersistAction> actionList,
        @NotNull SQLServerTableColumn column,
        @Nullable String description,
        boolean commentSet
    ) {
        final SQLServerTableBase table = column.getTable();
        actionList.add(
            new SQLDatabasePersistAction(
                "Set column comment",
                SQLServerUtils.getCommentStatement(table.getDatabase(), description, commentSet,
                    table.getSchema().getName(), table.isView() ? "view" : "table", table.getName(), column.getName())));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLObjectEditor<SQLServerTableColumn, SQLServerTableBase>.ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        addDropConstraintAction(actions, command.getObject());
        super.addObjectDeleteActions(monitor, executionContext, actions, command, options);
    }

    @Override
    public void renameObject(
        @NotNull DBECommandContext commandContext,
        @NotNull SQLServerTableColumn object,
        @NotNull Map<String, Object> options,
        @NotNull String newName
    ) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectRenameCommand command,
        @NotNull Map<String, Object> options)
    {
        final SQLServerTableColumn column = command.getObject();

        // The server takes the new name as it is, brackets would become part of it
        actions.add(
            new SQLDatabasePersistAction(
                "Rename column",
                    "EXEC " + SQLServerUtils.getSystemTableName(column.getTable().getDatabase(), "sp_rename") + " " +
                    SQLUtils.quoteString(column, column.getTable().getFullyQualifiedName(DBPEvaluationContext.DML) + "." +
                        column.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName())) +
                    ", " + SQLUtils.quoteString(column, DBUtils.getUnQuotedIdentifier(column.getDataSource(), command.getNewName())) + ", 'COLUMN'")
        );
    }

    /**
     * The statements as one block, which puts the DEFAULT constraint back when one of them fails. No transaction of its own: the
     * user may have one open. The server rolls that one back whole after a failed ALTER COLUMN (XACT_STATE is -1), and the
     * constraint with it. THROW came with SQL Server 2012; before it a comment has the statement that restores the constraint.
     */
    private static void addWithDefaultKept(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerTableColumn column
    ) throws DBException {
        SQLServerTableBase table = column.getTable();
        String constraintName = CommonUtils.notEmpty(column.getDefaultConstraintName());
        String restore = "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) //$NON-NLS-1$
            + " ADD CONSTRAINT " + column.getDataSource().getSQLDialect().getQuotedObjectName(constraintName) //$NON-NLS-1$
            + " DEFAULT " + column.readDefaultDefinition(monitor) + " FOR " + DBUtils.getQuotedIdentifier(column); //$NON-NLS-1$ //$NON-NLS-2$
        if (!column.getDataSource().isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2012_VERSION_MAJOR, 0)) {
            String comment = NLS.bind(SQLServerMessages.column_default_restore, table.getName() + "." + column.getName(), restore); //$NON-NLS-1$
            actionList.add(new SQLDatabasePersistActionComment(column.getDataSource(), comment));
            actionList.addAll(actions);
            return;
        }
        String constraint = DBUtils.getFullyQualifiedName(
            column.getDataSource(), table.getDatabase().getName(), table.getSchema().getName(), constraintName);
        StringBuilder sql = new StringBuilder("BEGIN TRY\n"); //$NON-NLS-1$
        for (DBEPersistAction action : actions) {
            sql.append("    ").append(action.getScript()).append(";\n"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        sql.append("END TRY\nBEGIN CATCH\n    IF XACT_STATE() <> -1 AND OBJECT_ID(") //$NON-NLS-1$
            .append(SQLUtils.quoteString(column.getDataSource(), constraint))
            .append(", N'D') IS NULL\n        ").append(restore).append(";\n    THROW;\nEND CATCH"); //$NON-NLS-1$ //$NON-NLS-2$
        actionList.add(new SQLDatabasePersistAction("Modify column", sql.toString())); //$NON-NLS-1$
    }

    private static void addDropConstraintAction(@NotNull List<DBEPersistAction> actions, @NotNull SQLServerTableColumn column) {
        if (column.getDefaultConstraintName() != null) {
            actions.add(new SQLDatabasePersistAction(
                "Drop default constraint",
                "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " DROP CONSTRAINT " + column.getDataSource().getSQLDialect().getQuotedObjectName(column.getDefaultConstraintName())
            ));
        }
    }
}
