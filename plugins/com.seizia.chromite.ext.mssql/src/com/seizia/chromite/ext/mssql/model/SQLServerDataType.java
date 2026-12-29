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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.generator.SQLGeneratorKindLiteral;
import com.seizia.chromite.model.struct.*;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SQL Server data type
 *
 * 설계: SQL 생성 틀의 값 자리({@link SQLGeneratorKindLiteral})에는 형식이 자기 데이터 종류의 리터럴을 받는지 답한다.
 * uniqueidentifier는 모델에서 문자 종류지만 {@code ''}를 거절하므로 받지 않는다고 답하고, 별칭 형식은 시스템 형식대로 답한다.
 * {@code timestamp}(rowversion)는 이름과 달리 binary(8)이므로 JDBC 형식 번호도 드라이버가 알리는 {@code BINARY}다. 결과 열은 드라이버의 번호
 * 대신 이 형식의 번호를 쓰므로({@code JDBCColumnMetaData}), 값 처리기가 글자로 받은 값을 binary·varbinary처럼 이진 표시 형식으로 바이트로 만든다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: uniqueidentifier(그 위의 별칭 형식 포함) 열의 틀 자리를 {@code NULL}로. {@code ''}로 INSERT·UPDATE·DELETE 틀이
 *   8169로 실패했다 (결함 477, docs/chromite/swing-explorer-object-actions.md "SQL 생성 틀이 실행되도록")
 * - 2026-12-19 Chromite: {@code timestamp}(rowversion)의 형식 번호를 {@code TIMESTAMP}에서 {@code BINARY}로. 필터 팝업에 칸의 글자를 넣은
 *   조건이 따옴표 없는 글자({@code rv = 00000000000007D4})가 되어 102로 실패했다 (결함 481, docs/chromite/swing-grid-column-filters.md)
 * - 2026-12-20 Chromite: 테이블 형식의 정의를 읽지 못하면 DDL이 오류로 멈춤. 오류를 로그에만 남기고 {@code -- DROP TYPE} 주석만 있는
 *   DDL을 돌려주었다 (결함 516, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-20 Chromite: 사용자 정의 형식의 SQL 이름({@link #getFullyQualifiedName}, UI 밖)을 {@code 스키마.형식}으로. 스키마 없이 쓴 열 형식이
 *   빈 DB에서 2715로 실패하거나 같은 이름의 dbo 형식이 되었고, 형식 DDL(테이블 형식의 CREATE TYPE 포함)·DROP TYPE도 dbo의 형식을 가리켰다. 스키마 이름은 형식과 함께 읽는다
 *   (탐색기의 스키마 목록에는 필터나 개체 없는 스키마로 빠질 수 있다) (결함 539, docs/chromite/model-fixes.md "SQL Server 사용자 정의 형식 열")
 * - 2026-12-20 Chromite: 테이블 형식의 개체를 스키마의 개체 목록에서 찾지 못하면 오류를 올림. {@code -- Error generating table DDL} 주석을
 *   정의로 돌려주었다(형식 목록만 새로 고친 뒤 만든 형식) (결함 540, docs/chromite/table-ddl-read-errors.md "SQL Server 테이블 형식")
 * - 2026-12-20 Chromite: CLR 형식의 DDL을 {@code CREATE TYPE … EXTERNAL NAME 어셈블리.[클래스]}로({@code sys.assembly_types}에서 읽음). 어셈블리를
 *   읽지 못하면 그렇다는 주석. 전에는 {@code CREATE TYPE … FROM 240}(102 오류)이었다. CLR·테이블 형식은 시스템 형식에 기대지 않는다
 *   ({@link #getSystemDataType}이 null) (결함 556, docs/chromite/model-fixes.md "SQL Server 형식 목록에 없는 형식")
 * - 2026-12-20 Chromite: 사용자 정의 형식의 설명(형식의 확장 속성 {@code MS_Description})을 형식 목록과 함께 읽어 보이고({@link #getDescription}이
 *   늘 null이었다), 주석을 쓰라는 DDL에서 {@code CREATE TYPE} 뒤에 씀. 테이블 형식은 열의 설명(형식 열의 확장 속성)도 쓴다 (결함 580,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-26 Chromite: 테이블 형식의 열 목록을 보일 때 그 기본 키도 읽음({@link #readAttributeKeys}, 작업 757,
 *   docs/chromite/column-key-icons.md)
 * - 2026-12-28 {@code geometry}도 이진 값. 행 복제와 테이블 복사가 "Can't copy object value"로 실패했다 (작업 1056,
 *   docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문과 읽지 못한 CLR 형식의 주석은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public class SQLServerDataType implements DBSDataType, SQLServerObject, DBPQualifiedObject, DBPScriptObject, DBSObjectWithScript, DBSEntity,
    SQLGeneratorKindLiteral, DBSAttributeKeyReader {

    private static final Log log = Log.getLog(SQLServerDataType.class);

    private final DBSObject owner;
    private final String name;
    private final int valueType;
    private final DBPDataKind dataKind;
    private final int systemTypeId;
    private final int userTypeId;
    private long schemaId;
    // Schema of a user type: its name in SQL text is schema.name (getFullyQualifiedName)
    private String schemaName;
    private int maxLength;
    private int scale;
    private int precision;
    private boolean nullable;
    private boolean userType;
    private boolean assemblyType;
    private String collationName;
    private int tableTypeId = 0;
    private int tableTypeSchemaId = 0;
    private String description;

    private boolean persisted;

    public SQLServerDataType(DBSObject owner, ResultSet dbResult) {
        this.owner = owner;

        String nameValue = JDBCUtils.safeGetString(dbResult, "name");
        this.name = DBUtils.getUnQuotedIdentifier(owner.getDataSource(), CommonUtils.notEmpty(nameValue));
        this.systemTypeId = JDBCUtils.safeGetInt(dbResult, "system_type_id");
        this.userTypeId = JDBCUtils.safeGetInt(dbResult, "user_type_id");
        this.schemaId = JDBCUtils.safeGetLong(dbResult, "schema_id");
        this.maxLength = JDBCUtils.safeGetInt(dbResult, "max_length");
        this.scale = JDBCUtils.safeGetInt(dbResult, "scale");
        this.precision = JDBCUtils.safeGetInt(dbResult, "precision");

        this.nullable = JDBCUtils.safeGetInt(dbResult, "is_nullable") != 0;
        this.userType = JDBCUtils.safeGetInt(dbResult, "is_user_defined") != 0;
        // Read with the type (SQLServerDatabase's type list): the schema list may leave the schema out (filter, no objects)
        this.schemaName = userType ? JDBCUtils.safeGetString(dbResult, "schema_name") : null;
        this.assemblyType = JDBCUtils.safeGetInt(dbResult, "is_assembly_type") != 0;
        boolean isTableType = JDBCUtils.safeGetInt(dbResult, "is_table_type") != 0;

        this.collationName = JDBCUtils.safeGetString(dbResult, "collation_name");
        // Read with the user types (SQLServerDatabase's type list); system types have none
        this.description = userType ? JDBCUtils.safeGetString(dbResult, "description") : null;

        if (isTableType) {
            this.tableTypeId = JDBCUtils.safeGetInt(dbResult, "type_table_object_id");
            this.tableTypeSchemaId = JDBCUtils.safeGetInt(dbResult, "type_table_schema_id");
        }

        if (userType) {
            // 243: the base of table types; a CLR type's base (240) is no system type either
            if (systemTypeId == SQLServerConstants.TABLE_TYPE_SYSTEM_ID || assemblyType) {
                this.dataKind = DBPDataKind.OBJECT;
                this.valueType = Types.OTHER;
            } else {
                SQLServerDataType systemDataType = getSystemDataType();
                this.dataKind = systemDataType == null ? DBPDataKind.UNKNOWN : systemDataType.getDataKind();
                this.valueType = systemDataType == null ? Types.OTHER : systemDataType.getTypeID();
            }
        } else {
            this.dataKind = getDataKindByName(this.name);
            this.valueType = getDataTypeIDByName(this.name);
        }

        this.persisted = true;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return (SQLServerDataSource) owner.getDataSource();
    }

    @Property(order = 80)
    @Override
    public long getObjectId() {
        return userTypeId;
    }

    public boolean isUserType() {
        return userType;
    }

    long getSchemaId() {
        return schemaId;
    }

    @Property(order = 5)
    @Nullable
    public SQLServerSchema getSchema(DBRProgressMonitor monitor) throws DBException {
        return owner instanceof SQLServerDatabase db ? db.getSchema(monitor, schemaId) : null;
    }

    @Nullable
    public SQLServerSchema getSysSchema(DBRProgressMonitor monitor) throws DBException {
        if (owner instanceof SQLServerDatabase db) {
            return db.getSysSchema(monitor);
        } else {
            if (owner instanceof SQLServerDataSource ds) {
                return ds.getDefaultDatabase(monitor) != null ? ds.getDefaultDatabase(monitor).getSysSchema(monitor) : null;
            }
        }
        return null;
    }

    /**
     * The system type the type is based on (itself for a system type), or null for a table or CLR type, whose base is no
     * system type.
     */
    @Nullable
    public SQLServerDataType getSystemDataType() {
        if (userType) {
            return getDataSource().getSystemDataType(systemTypeId);
        }
        return this;
    }

    /**
     * Whether false, 0 or '' (the literal of the type's data kind) is a value of the type. uniqueidentifier is a string to the
     * model but refuses '' (8169); an alias type answers as its system type. The other string and numeric types take it.
     */
    @Override
    public boolean takesKindLiteral() {
        SQLServerDataType systemType = getSystemDataType();
        return systemType == null || !SQLServerConstants.TYPE_UNIQUEIDENTIFIER.equalsIgnoreCase(systemType.getName());
    }

    public SQLServerDatabase getContainer() {
        if (owner instanceof SQLServerDatabase) return (SQLServerDatabase) owner;
        return null;
    }

    @Override
    public SQLServerDatabase getDatabase() {
        if (owner instanceof SQLServerDatabase) {
            return (SQLServerDatabase) owner;
        }
        return ((SQLServerDataSource) owner).getDefaultDatabase(new VoidProgressMonitor()); // Monitor is not significant here, so we can use Void monitor
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder sql = new StringBuilder();
        sql.append(SQLUtils.toCommentLines(getDataSource(), "DROP TYPE " + getFullyQualifiedName(DBPEvaluationContext.DDL) + ";")) //$NON-NLS-1$ //$NON-NLS-2$
            .append("\n\n"); //$NON-NLS-1$
        if (assemblyType) {
            sql.append(getAssemblyTypeDefinition(monitor));
        } else if (tableTypeId == 0) {
            SQLServerDataType systemDataType = getSystemDataType();
            if (systemDataType == null) {
                throw new DBException("Base type of " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " not found");
            }
            sql.append("CREATE TYPE ").append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append("\n").append("FROM ");
            String typeName = systemDataType.getName();
            sql.append(typeName.toUpperCase(Locale.ENGLISH));
            int displayMaxLength = SQLServerUtils.getDisplayMaxLength(getDataSource(), typeName, maxLength);
            SQLServerTypedObject serverTypedObjects = new SQLServerTypedObject(typeName, getDataTypeIDByName(typeName), dataKind, scale, precision, displayMaxLength);
            String modifiers = SQLUtils.getColumnTypeModifiers(getDataSource(), serverTypedObjects, typeName, dataKind);
            if (modifiers != null) {
                sql.append(modifiers);
            }
            if (!nullable) {
                sql.append(" NOT NULL;");
            }
        } else {
            // A read error stops the DDL: only its DROP comment would be left, which looks like a type with no definition
            SQLServerTableType tableType = getTableType(monitor);
            if (tableType == null) {
                // The table type's object is looked up in its schema's object list, which may have been read before the
                // type was created: the database's refresh reads both lists again
                throw new DBException("Table type " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found (refresh the database)");
            }
            // The CREATE TYPE name of the table type, with its schema like the DROP TYPE comment
            options.put(DBPScriptObject.OPTION_USE_SPECIAL_NAME, getFullyQualifiedName(DBPEvaluationContext.DDL));
            String objectDefinitionText = tableType.getObjectDefinitionText(monitor, options);
            sql.append(objectDefinitionText);
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            return SQLServerUtils.appendCommentStatements(sql.toString(), getCommentStatements(monitor, sql.toString()));
        }
        return sql.toString();
    }

    /**
     * The statements of the descriptions of the type and, for a table type, of its columns, for its DDL: CREATE TYPE need not
     * stand alone in its batch. None when the DDL creates nothing (a CLR type whose assembly can't be read is a comment).
     */
    @NotNull
    private List<String> getCommentStatements(@NotNull DBRProgressMonitor monitor, @NotNull String ddl) throws DBException {
        List<String> statements = new ArrayList<>();
        if (!persisted || CommonUtils.isEmpty(schemaName) || CommonUtils.isEmptyTrimmed(SQLUtils.stripComments(getDataSource().getSQLDialect(), ddl))) {
            return statements;
        }
        SQLServerDatabase database = getDatabase();
        if (!CommonUtils.isEmpty(description)) {
            statements.add(SQLServerUtils.getLevelCommentStatement(database, description, false, "schema", schemaName, "type", name));
        }
        if (tableTypeId != 0) {
            SQLServerTableType tableType = getTableType(monitor);
            if (tableType != null) {
                for (SQLServerTableColumn column : CommonUtils.safeCollection(tableType.getAttributes(monitor))) {
                    if (!CommonUtils.isEmpty(column.getDescription())) {
                        statements.add(SQLServerUtils.getLevelCommentStatement(database, column.getDescription(), false,
                            "schema", schemaName, "type", name, "column", column.getName()));
                    }
                }
            }
        }
        return statements;
    }

    /**
     * {@code CREATE TYPE ... EXTERNAL NAME assembly.[class]} of a CLR type, from {@code sys.assembly_types}. The assembly's
     * name is visible only with a permission on the assembly: without it a comment says so, since a CLR type has no
     * {@code FROM} form.
     */
    @NotNull
    private String getAssemblyTypeDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerDatabase database = getDatabase();
        String assemblyName = null;
        String assemblyClass = null;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the assembly of CLR type " + getName());
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT a.name, t.assembly_class FROM " + SQLServerUtils.getSystemTableName(database, "assembly_types") + " t\n" +
                 "LEFT JOIN " + SQLServerUtils.getSystemTableName(database, "assemblies") + " a ON a.assembly_id = t.assembly_id\n" +
                 "WHERE t.user_type_id = ?")) {
            dbStat.setInt(1, userTypeId);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (dbResult.next()) {
                    assemblyName = dbResult.getString(1);
                    assemblyClass = dbResult.getString(2);
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        String typeName = getFullyQualifiedName(DBPEvaluationContext.DDL);
        if (CommonUtils.isEmpty(assemblyName) || CommonUtils.isEmpty(assemblyClass)) {
            return SQLUtils.toCommentLines(
                getDataSource(), "CREATE TYPE " + typeName + " EXTERNAL NAME: the assembly of this CLR type can't be read") + "\n";
        }
        // The class name holds its namespace's dots: always bracketed
        return "CREATE TYPE " + typeName + "\nEXTERNAL NAME " + getDataSource().getSQLDialect().getQuotedObjectName(assemblyName) + "." +
            DBUtils.getQuotedIdentifier(getDataSource(), assemblyClass, true, true);
    }

    @NotNull
    @Override
    public String getTypeName() {
        return getFullyQualifiedName(DBPEvaluationContext.DDL);
    }

    @NotNull
    @Property(order = 70)
    @Override
    public String getFullTypeName() {
        return DBUtils.getFullTypeName(this);
    }

    @Override
    public int getTypeID() {
        return valueType;
    }

    @NotNull
    @Override
    public DBPDataKind getDataKind() {
        return dataKind;
    }

    @Nullable
    @Override
    @Property(order = 20)
    public Integer getScale() {
        return scale == 0 ? null : scale;
    }

    @Nullable
    @Override
    @Property(order = 21)
    public Integer getPrecision() {
        return precision == 0 ? null : precision;
    }

    @Override
    @Property(order = 22)
    public long getMaxLength() {
        SQLServerDataType systemDataType = getSystemDataType();
        return systemDataType == null ? maxLength : SQLServerUtils.getDisplayMaxLength(getDataSource(), systemDataType.getName(), maxLength);
    }

    @Override
    public long getTypeModifiers() {
        return 0;
    }

    @Override
    public int getMinScale() {
        return scale;
    }

    @Override
    public int getMaxScale() {
        return scale;
    }

    @Property(order = 23)
    public boolean isNullable() {
        return nullable;
    }

    @Property(order = 24)
    public boolean isAssemblyType() {
        return assemblyType;
    }

    @Property(order = 25)
    public boolean isTableType() {
        return tableTypeId != 0;
    }

    @Property(order = 26)
    public String getCollationName() {
        return collationName;
    }

    public int getTableTypeId() {
        return tableTypeId;
    }

    @NotNull
    @Override
    public DBCLogicalOperator[] getSupportedOperators(@NotNull DBSTypedObject attribute) {
        return DBUtils.getDefaultOperators(this);
    }

    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    @Override
    public DBSObject getParentObject() {
        return owner;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    public String getName() {
        return name;
    }

    @Nullable
    @Override
    public Object geTypeExtension() {
        return userTypeId;
    }

    public SQLServerDataType getComponentType(@NotNull DBRProgressMonitor monitor) {
        return null;
    }

    /**
     * A user type (alias, table or CLR type) is named with its schema in SQL text: SQL Server looks an unqualified type
     * name up in the default schema (dbo) only, so a column, a parameter, CREATE TYPE and DROP TYPE of a type in another
     * schema would fail (2715) or use dbo's type of the same name. A type name takes one prefix at most, so the database is
     * not part of it. The UI keeps the plain name. System types have no schema.
     */
    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (userType && context != DBPEvaluationContext.UI && !CommonUtils.isEmpty(schemaName)) {
            return getDataSource().getSQLDialect().getQuotedObjectName(schemaName) + "." + DBUtils.getQuotedIdentifier(this);
        }
        return name;
    }

    @Override
    public String toString() {
        return getFullyQualifiedName(DBPEvaluationContext.UI);
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    public static DBPDataKind getDataKindByName(String systemTypeName) {
        switch (systemTypeName) {
            case SQLServerConstants.TYPE_CHAR:
            case SQLServerConstants.TYPE_NCHAR:
            case SQLServerConstants.TYPE_NTEXT:
            case SQLServerConstants.TYPE_NVARCHAR:
            case SQLServerConstants.TYPE_VARCHAR:
            case SQLServerConstants.TYPE_TEXT:
            case "sysname":
                return DBPDataKind.STRING;

            case SQLServerConstants.TYPE_TINYINT:
            case SQLServerConstants.TYPE_BIGINT:
            case SQLServerConstants.TYPE_BIT:
            case SQLServerConstants.TYPE_INT:
            case SQLServerConstants.TYPE_NUMERIC:
            case SQLServerConstants.TYPE_REAL:
            case SQLServerConstants.TYPE_SMALLINT:
            case SQLServerConstants.TYPE_DECIMAL:
            case SQLServerConstants.TYPE_FLOAT:
            case SQLServerConstants.TYPE_MONEY:
            case SQLServerConstants.TYPE_SMALLMONEY:
                return DBPDataKind.NUMERIC;

            case SQLServerConstants.TYPE_DATETIME:
            case SQLServerConstants.TYPE_DATETIME2:
            case SQLServerConstants.TYPE_SMALLDATETIME:
            case SQLServerConstants.TYPE_DATE:
            case SQLServerConstants.TYPE_TIME:
                return DBPDataKind.DATETIME;

            case SQLServerConstants.TYPE_DATETIMEOFFSET:
                return DBPDataKind.DATETIME;

            case SQLServerConstants.TYPE_BINARY:
            case SQLServerConstants.TYPE_VARBINARY:
            case SQLServerConstants.TYPE_TIMESTAMP:
                return DBPDataKind.BINARY;

            case SQLServerConstants.TYPE_IMAGE:
                return DBPDataKind.CONTENT;

            case SQLServerConstants.TYPE_UNIQUEIDENTIFIER:
                return DBPDataKind.STRING;

            case SQLServerConstants.TYPE_GEOMETRY:
            case SQLServerConstants.TYPE_GEOGRAPHY:
            case SQLServerConstants.TYPE_HIERARCHYID:
                return DBPDataKind.BINARY;

            case SQLServerConstants.TYPE_SQL_VARIANT:
                return DBPDataKind.OBJECT;

            case SQLServerConstants.TYPE_XML:
                return DBPDataKind.CONTENT;

            default:
                return DBPDataKind.OBJECT;
        }
    }

    public static int getDataTypeIDByName(String systemTypeName) {
        switch (systemTypeName) {
            case "char":
                return Types.CHAR;
            case "nchar":
                return Types.NCHAR;
            case "ntext":
            case "nvarchar":
                return Types.NVARCHAR;
            case "varchar":
            case "text":
                return Types.VARCHAR;

            case "sysname":
                return Types.VARCHAR;

            case "tinyint":
                return Types.TINYINT;
            case "bigint":
                return Types.BIGINT;
            case "bit":
                return Types.BIT;
            case "int":
                return Types.INTEGER;
            case "numeric":
                return Types.NUMERIC;
            case "real":
                return Types.REAL;
            case "smallint":
                return Types.SMALLINT;
            case "decimal":
                return Types.DECIMAL;
            case "float":
                return Types.FLOAT;

            case "date":
                return Types.DATE;
            case "datetime":
            case "datetime2":
                return Types.TIMESTAMP;
            case "smalldatetime":
                return Types.TIMESTAMP;
            case "time":
                return Types.TIME;
            case "timestamp":
                // rowversion: binary(8), not a date-time; the driver reports it as BINARY too
                return Types.BINARY;
            case "datetimeoffset":
                return Types.VARCHAR;
            case "binary":
                return Types.BINARY;
            case "image":
            case "varbinary":
                return Types.VARBINARY;
            case "uniqueidentifier":
                return Types.VARBINARY;

            case "geography":
            case "geometry":
            case "hierarchyid":
                return Types.BINARY;
            case "money":
            case "smallmoney":
            case "sql_variant":
                return Types.OTHER;

            case "xml":
                return Types.SQLXML;

            default:
                return Types.OTHER;
        }
    }

    @Override
    public void setObjectDefinitionText(String source) {
        
    }

    @NotNull
    @Override
    public DBSEntityType getEntityType() {
        return DBSEntityType.TYPE;
    }

    @Nullable
    @Override
    public List<SQLServerTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerTableType type = getTableType(monitor);
        if (type != null) {
            return type.getAttributes(monitor);
        }
        return null;
    }

    @Nullable
    @Override
    public SQLServerTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName) throws DBException {
        SQLServerTableType type = getTableType(monitor);
        if (type != null) {
            return type.getAttribute(monitor, attributeName);
        }
        return null;
    }

    @Nullable
    @Override
    public Collection<SQLServerTableUniqueKey> getConstraints(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerTableType type = getTableType(monitor);
        if (type != null) {
            return type.getConstraints(monitor);
        }
        return null;
    }

    @Override
    public void readAttributeKeys(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerTableType type = getTableType(monitor);
        if (type != null) {
            type.readAttributeKeys(monitor);
        }
    }

    private SQLServerTableType getTableType(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isTableType()) {
            return null;
        }
        SQLServerSchema sysSchema = owner instanceof SQLServerDatabase db ? db.getSchema(monitor, tableTypeSchemaId) : null;
        if (sysSchema != null) {
            SQLServerTableType tableType = sysSchema.getTableType(monitor, tableTypeId);
            if (tableType != null) {
                return tableType;
            } else {
                log.debug("Table type " + tableTypeId + " not found in schema " + sysSchema.getName());
            }
        } else {
            log.debug("Table type " + tableTypeId + " schema " + tableTypeSchemaId + " not found in database");
        }
        return null;
    }

    @Override
    public Collection<SQLServerTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    @Override
    public Collection<SQLServerTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }


}
