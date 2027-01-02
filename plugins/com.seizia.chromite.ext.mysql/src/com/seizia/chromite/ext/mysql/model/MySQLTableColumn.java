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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPOrderedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.gis.GisAttribute;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCColumnKeyType;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableColumn;
import com.seizia.chromite.model.meta.IPropertyValueListProvider;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSTableColumn;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * MySQLTableColumn
 *
 * 설계: a generated column (VIRTUAL or STORED) is known by its EXTRA text, as information_schema.COLUMNS gives it on MySQL
 * and MariaDB ("VIRTUAL GENERATED", "STORED GENERATED"); "DEFAULT_GENERATED" marks an expression default, not a generated
 * column. The server makes its value and refuses one given by INSERT or UPDATE ({@link #isGeneratedAlways()}).
 * AUTO_INCREMENT takes a given value, so it is only auto-generated.
 * The ENUM and SET labels are read from COLUMN_TYPE with its escapes undone ({@link #parseEnumValues}), so they are the
 * values the server stores; the DDL keeps the COLUMN_TYPE text as the server wrote it ({@link #getFullTypeName()}).
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 생성 열은 데이터베이스가 늘 값을 만드는 열({@link #isGeneratedAlways()}): 결과 그리드에서 읽기 전용
 *   (결함 460, docs/chromite/swing-grid-editing.md "데이터베이스가 만드는 열")
 * - 2026-12-19 Chromite: ENUM·SET 허용 값을 읽을 때 COLUMN_TYPE의 역슬래시 이스케이프를 풂({@link #parseEnumValues}): 줄바꿈이 든 값이
 *   {@code a\nb} 글자가 되어 결과 그리드의 ENUM 목록·SET 확인란이 저장된 값과 맞지 않던 것(결함 488, docs/chromite/swing-grid-editing.md "ENUM")
 * - 2026-12-27 생성 열의 식을 드라이버가 아니라 서버를 보고 읽음. MySQL 8에 MariaDB 드라이버면 식을 몰라 열을 고치는 문장에서 정의가 빠졌다 (작업 824, docs/chromite/mysql-server-kind.md)
 * - 2026-12-27 Chromite: 생성 열의 식을 MariaDB에서도 읽고, MySQL이 바꿔 적은 글을 되돌림({@link MySQLGenerationExpression})
 *   (작업 845, docs/chromite/mysql-generated-columns.md)
 * - 2026-12-27 문자 집합을 서버에서 읽은 것으로 되돌리면 읽은 정렬 규칙도 돌아옴({@link #setCharset}). 취소한 뒤 다른 것을 고치면 열의
 *   정렬 규칙이 바뀌었다 (작업 873, docs/chromite/model-fixes.md "MySQL·MariaDB 열의 문자 집합 바꾸기를 취소하기")
 * - 2026-12-27 앱의 목록에 없는 정렬 규칙도 서버가 알려 준 이름으로 가짐({@link #readCollation}): 열을 고치는 문장에서 빠지면 서버가 열을 테이블의
 *   문자 집합으로 바꾼다 (작업 876, docs/chromite/model-fixes.md "MariaDB의 uca1400 정렬 규칙")
 * - 2026-12-27 다른 서버에서 온 정렬 규칙의 이름을 받음({@link #setCollationName}): 스키마 비교가 새 열에 넣지 않아 대상의 문자 집합으로
 *   만들어졌다 (작업 881, docs/chromite/schema-compare.md "열의 문자 집합과 정렬 규칙")
 * - 2026-12-27 정수와 비트 열에 들어가지 않는 수를 거절함({@link #checkWrittenValue}). 서버는 strict 모드가 아니거나 INSERT IGNORE이면 가장
 *   가까운 값을 말없이 저장한다 (작업 937, docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 숫자 열에 넣는 숫자가 아닌 글자도 거절함: 그런 서버는 앞의 숫자만 저장한다 (작업 952, 같은 문서 "숫자 뒤에 남는 글자")
 * - 2026-12-28 다른 형식의 열도 바꿔 저장될 값을 거절함({@link MySQLValueCheck}). 거절하기 전에 열의 형식이 그대로인지 서버에 물음: 열을
 *   넓힌 뒤에도 전에 연 그리드가 거절했다 (작업 1081, 같은 문서 "MySQL·MariaDB가 바꿔 저장하는 값")
 * - 2026-12-28 세션의 sql_mode에 달린 값도 거절함({@link MySQLSessionValueCheck}): 달력에 없는 날짜, NOT NULL 열의 NULL (작업 1091, 같은 문서
 *   "sql_mode에 달린 값")
 * - 2026-12-28 기원전 날짜를 거절함: 서기 날짜로 저장되었다 (작업 968, docs/chromite/bc-dates.md "다른 달력의 날짜")
 * - 2026-12-28 기본값을 서버가 알려 주는 방식에 맞게 읽음({@link #getDefaultText}): 글자 NULL이 사라지고 {@code (uuid())}가 글자 'uuid()'가 되었다. 열의
 *   주석만 고쳐도 그랬다 (작업 1102, docs/chromite/model-fixes.md "MySQL·MariaDB 열의 기본값")
 * - 2026-12-28 YEAR의 기본값에 따옴표를 붙이지 않음: MariaDB의 같은 기본값과 다르게 보였다 (작업 1138, docs/chromite/schema-compare.md
 *   "MySQL과 MariaDB의 기본값")
 * - 2026-12-29 MySQL 8의 {@code geomcollection}을 {@code geometrycollection}으로 읽음: 공간 형식으로 알지 못해 값이 SRID 없는 글이 되고, MariaDB로 옮기는
 *   CREATE TABLE이 거절되었다 (작업 1179, docs/chromite/model-fixes.md "MySQL 8의 GEOMETRYCOLLECTION")
 * - 2026-12-29 INVISIBLE 열과 MySQL이 스스로 만든 키를 가려냄({@link #isInvisible}, {@link #isGeneratedInvisibleKey}) (작업 1246,
 *   docs/chromite/swing-data-transfer.md "INVISIBLE 열")
 * - 2026-12-29 Chromite: 스키마 비교가 생성 열의 식과 종류를 {@link DBSAttributeGenerated}로 읽고 정함 (작업 853,
 *   docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-29 Chromite: 열의 CHECK를 숨은 속성으로 읽고 정함({@link #getCheckCondition}). 스키마 비교의 스크립트만 쓴다 (작업 1154,
 *   docs/chromite/schema-compare.md "MariaDB의 열에 붙은 CHECK")
 * - 2027-01-02 Chromite: {@link #startNumbering}: 번호를 옮기지 않는 데이터 전송의 새 테이블에서 열이 스스로 번호를 매김 (작업 1395,
 *   docs/chromite/swing-data-transfer.md "번호를 옮기지 않는 새 테이블")
 * - 2027-01-02 Chromite: {@link #isValueNeeded}: 기본 키의 열은 strict 모드가 아니어도 값이 필요함. 모든 행이 같은 키를 받아 INSERT IGNORE가 첫 행만
 *   남겼다 (작업 1463, 같은 문서의 같은 곳)
 */
public class MySQLTableColumn
    extends JDBCTableColumn<MySQLTableBase>
    implements DBSTableColumn, DBPScriptObject, DBSTypedObjectExt3, DBPNamedObject2, DBPOrderedObject, GisAttribute, DBSDescriptionEditable,
    DBSAttributeGenerated, DBSAttributeCollation, DBSAttributeValueGuard, DBSAttributeNumbering
{

    // The whole numbers by all their names, with or without UNSIGNED. MySQL 8.4 takes no other type
    private static final Pattern AUTO_INCREMENT_TYPE = Pattern.compile("(?i)((tiny|small|medium|middle|big)?int|integer|int[12348])\\b.*"); //$NON-NLS-1$
    // The kind of a generated column in EXTRA. Another one is STORED, PERSISTENT in old MariaDB
    private static final String VIRTUAL = "VIRTUAL";
    private static final Log log = Log.getLog(MySQLTableColumn.class);

    // Two names of one character set: servers before MySQL 8.0.29 and MariaDB 10.6 give their collations with the old one
    private static final String CHARSET_UTF8 = "utf8"; //$NON-NLS-1$
    private static final String CHARSET_UTF8MB3 = "utf8mb3"; //$NON-NLS-1$

    // Written without parentheses, though MySQL 8 marks it as an expression
    private static final Pattern CURRENT_TIMESTAMP = Pattern.compile("CURRENT_TIMESTAMP(?:\\(\\d*\\))?", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    public enum KeyType implements JDBCColumnKeyType {
        PRI,
        UNI,
        MUL,
        DUP, AGG; // StarRocks

        @Override
        public boolean isInUniqueKey()
        {
            return this == PRI || this == UNI;
        }

        @Override
        public boolean isInReferenceKey()
        {
            return this == MUL;
        }
    }

    private String comment;
    private long charLength;
    private MySQLCollation collation;
    // As read from the server, for undoing a change of the character set
    @Nullable
    private MySQLCollation storedCollation;
    private KeyType keyType;
    private String extraInfo;
    // Only for getCheckCondition
    @Nullable
    private String serverCheckCondition;
    @Nullable
    private String newCheckCondition;
    private String genExpression;
    private long modifiers;
    private Integer srid;

    private String fullTypeName;
    private List<String> enumValues;
    // Of the present type
    @Nullable
    private MySQLValueCheck valueCheck;

    public MySQLTableColumn(MySQLTableBase table)
    {
        super(table, false);
    }

    public MySQLTableColumn(
        MySQLTableBase table,
        ResultSet dbResult)
        throws DBException
    {
        super(table, true);
        loadInfo(dbResult);
    }

    // Copy constructor
    public MySQLTableColumn(
        DBRProgressMonitor monitor, MySQLTableBase table,
        DBSEntityAttribute source)
        throws DBException
    {
        super(table, source, false);
        this.comment = source.getDescription();
        if (source instanceof MySQLTableColumn) {
            MySQLTableColumn mySource = (MySQLTableColumn)source;
            this.charLength = mySource.charLength;
            this.collation = mySource.collation;
            this.keyType = mySource.keyType;
            this.extraInfo = mySource.extraInfo;
            this.genExpression = mySource.genExpression;
            this.fullTypeName = mySource.fullTypeName;
            if (mySource.enumValues != null) {
                this.enumValues = new ArrayList<>(mySource.enumValues);
            }
        } else {
            this.collation = table.getContainer().getAdditionalInfo(monitor).getDefaultCollation();
            this.fullTypeName = DBUtils.getFullTypeName(this);
        }
    }

    /**
     * Every change of the column sends its collation. Left out because the app doesn't know it, the server would convert the
     * column to the character set of the table, so one that is not in the list is made from its name.
     */
    @Nullable
    private MySQLCollation readCollation(@NotNull ResultSet dbResult) {
        MySQLDataSource dataSource = getDataSource();
        String name = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLLATION_NAME);
        MySQLCollation known = dataSource.getCollation(name);
        String charsetName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_CHARACTER_SET_NAME);
        if (known != null || CommonUtils.isEmpty(name) || CommonUtils.isEmpty(charsetName) || !dataSource.supportsCollations()) {
            return known;
        }
        MySQLCharset charset = dataSource.getCharset(charsetName);
        return new MySQLCollation(charset == null ? new MySQLCharset(dataSource, charsetName) : charset, name);
    }

    private void loadInfo(ResultSet dbResult)
        throws DBException
    {
        name = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_NAME);
        ordinalPosition = JDBCUtils.safeGetInt(dbResult, MySQLConstants.COL_ORDINAL_POSITION);
        String typeName = MySQLUtils.getCommonTypeName(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_DATA_TYPE));
        assert typeName != null;
        String keyTypeName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_KEY);
        if (!CommonUtils.isEmpty(keyTypeName)) {
            try {
                keyType = KeyType.valueOf(keyTypeName);
            } catch (IllegalArgumentException e) {
                log.debug(e);
            }
        }
        setTypeName(typeName);
        setValueType(MySQLUtils.typeNameToValueType(typeName));
        DBSDataType dataType = getDataSource().getLocalDataType(typeName);
        this.charLength = JDBCUtils.safeGetLong(dbResult, MySQLConstants.COL_CHARACTER_MAXIMUM_LENGTH);
        if (this.charLength <= 0) {
            if (dataType != null) {
                setMaxLength(CommonUtils.toInt(dataType.getPrecision()));
            }
        } else {
            setMaxLength(this.charLength);
        }
        this.comment = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_COMMENT);
        this.required = !"YES".equals(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_IS_NULLABLE));
        this.setScale(JDBCUtils.safeGetInteger(dbResult, MySQLConstants.COL_NUMERIC_SCALE));
        this.setPrecision(JDBCUtils.safeGetInteger(dbResult, MySQLConstants.COL_NUMERIC_PRECISION));
        String defaultValue = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_DEFAULT);
        this.extraInfo = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_EXTRA);
        if (defaultValue != null) {
            setDefaultValue(getDefaultText(defaultValue));
        }
        this.collation = readCollation(dbResult);
        this.storedCollation = this.collation;

        this.autoGenerated = extraInfo != null && extraInfo.contains(MySQLConstants.EXTRA_AUTO_INCREMENT);

        this.fullTypeName = MySQLUtils.getCommonTypeName(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_TYPE));
        if (!CommonUtils.isEmpty(fullTypeName) && (isTypeEnum() || isTypeSet())) {
            enumValues = parseEnumValues(fullTypeName);
        }

        if (isGeneratedAlways()) {
            // It has none. MariaDB reports NULL, which would be written into the statement and refused
            setDefaultValue(null);
            genExpression = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_GENERATION_EXPRESSION);
            if (genExpression != null && !getDataSource().isMariaDBServer()) {
                genExpression = MySQLGenerationExpression.restore(genExpression);
            }
        }

        for (String modifier : CommonUtils.notEmpty(fullTypeName).toLowerCase().split(" ")) {
            switch (modifier) {
                case "zerofill":
                    modifiers |= DBSTypedObject.TYPE_MOD_NUMBER_LEADING_ZEROES;
                    break;
                case "unsigned":
                    modifiers |= DBSTypedObject.TYPE_MOD_NUMBER_UNSIGNED;
                    break;
            }
        }

        if (MySQLUtils.isColumnSridSupported(getDataSource())) {
            srid = JDBCUtils.safeGetInteger(dbResult, MySQLConstants.COL_SRS_ID);
        }
    }

    /**
     * The text that follows DEFAULT in the definition of the column, from its COLUMN_DEFAULT.
     */
    @NotNull
    private String getDefaultText(@NotNull String value) {
        if (getDataSource().isDefaultWrittenAsSql()) {
            return value;
        }
        if (CommonUtils.notEmpty(extraInfo).contains(MySQLConstants.EXTRA_INFO_DEFAULT_GENERATED)) {
            if (CURRENT_TIMESTAMP.matcher(value).matches()) {
                return value;
            }
            // Only an expression in parentheses is taken. The server refuses one that can't be restored, for its escapes
            String expression = CommonUtils.notNull(MySQLGenerationExpression.restore(value), value);
            return expression.startsWith("(") ? expression : "(" + expression + ")";
        }
        return switch (getDataKind()) {
            // Also a text like NULL, 'a' with its quotes or uuid(): it is the value itself
            case STRING -> SQLUtils.quoteString(getDataSource(), value);
            // The digits of a YEAR alone are a number, as MariaDB gives it too
            case DATETIME -> !value.isEmpty() && Character.isDigit(value.charAt(0)) && !CommonUtils.isInt(value) ? "'" + value + "'" : value;
            default -> value;
        };
    }

    /**
     * Without the strict sql_mode, and for INSERT IGNORE in any mode, the server stores the nearest number of the column, or
     * the digits at the beginning of a text, and only warns.
     */
    @Override
    public void checkWrittenValue(@Nullable Object value) throws DBCException {
        DBCException refusal = value == null ? null : getRefusal(value);
        if (refusal != null && !isTypeChanged()) {
            throw refusal;
        }
    }

    @NotNull
    @Override
    public DBSAttributeValueGuard getSessionGuard(@NotNull DBCSession session, @NotNull NullUse nullUse) {
        return new MySQLSessionValueCheck(this, session, nullUse);
    }

    /**
     * Whether a session without the strict sql_mode may store another date. The answer needs its sql_mode.
     */
    boolean isDateChanged(@NotNull Object value, @NotNull Collection<String> modes) {
        return fullTypeName != null && getValueCheck(fullTypeName).isDateChanged(value, modes);
    }

    @Nullable
    private DBCException getRefusal(@NotNull Object value) throws DBCException {
        if (value instanceof Number number && MySQLUtils.isOutOfRange(
            number,
            CommonUtils.notEmpty(getTypeName()),
            CommonUtils.notEmpty(fullTypeName).toLowerCase(Locale.ENGLISH).contains("unsigned"),
            CommonUtils.toInt(getPrecision(), 1))
        ) {
            return DBValueFormatting.getOutOfRangeError(value, getName(), this);
        }
        // The value handler of a number column leaves only what is no number as text, except the bits of a BIT(n)
        if (value instanceof String && getDataKind() == DBPDataKind.NUMERIC &&
            (getTypeID() != Types.BIT || CommonUtils.toInt(getPrecision(), 1) <= 1)
        ) {
            return DBValueFormatting.getNotBoundError(value, this);
        }
        if (getTypeID() != Types.TIME && getDataKind() == DBPDataKind.DATETIME && !DateTimeDataFormatter.isGregorianDay(value)) {
            return DBValueFormatting.getOtherCalendarError(value, this);
        }
        return fullTypeName == null ? null : getValueCheck(fullTypeName).getRefusal(this, value);
    }

    /**
     * A grid keeps the columns it was read with. A user whose value was refused can widen the column and save again, so before a
     * refusal the server is asked whether the column still has the type and the character set.
     */
    private boolean isTypeChanged() {
        try (JDBCSession session = DBUtils.openMetaSession(new VoidProgressMonitor(), this, "Read the type of the column")) {
            String type = JDBCUtils.queryString(
                session,
                "SELECT CONCAT(COLUMN_TYPE, ' ', COALESCE(COLLATION_NAME, '')) FROM information_schema.COLUMNS " + //$NON-NLS-1$
                    "WHERE TABLE_SCHEMA=? AND TABLE_NAME=? AND COLUMN_NAME=?", //$NON-NLS-1$
                getTable().getContainer().getName(), getTable().getName(), getName());
            return type != null && !type.equals(fullTypeName + " " + (collation == null ? "" : collation.getName()));
        } catch (Exception e) {
            log.debug("Error reading the type of the column", e);
            return false;
        }
    }

    @NotNull
    private MySQLValueCheck getValueCheck(@NotNull String type) {
        MySQLValueCheck check = valueCheck;
        if (check == null || !check.isOf(type)) {
            check = new MySQLValueCheck(type);
            valueCheck = check;
        }
        return check;
    }

    /**
     * Reads the labels of an ENUM or SET type from its COLUMN_TYPE text. MySQL 8.4 and MariaDB 11 quote each label, write
     * a quote as two quotes and a backslash, line feed, carriage return and NUL as {@code \\}, {@code \n}, {@code \r} and
     * {@code \0}, whatever the sql_mode (NO_BACKSLASH_ESCAPES too); every other character is written as it is (tab,
     * Ctrl+Z, non-ASCII). The labels are the values the server stores: the result grid's ENUM list and SET check boxes
     * compare them with stored values and write them as the new value.
     */
    static List<String> parseEnumValues(String typeName) {
        List<String> values = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        int pos = 0;
        while (true) {
            int startPos = typeName.indexOf('\'', pos);
            if (startPos < 0) {
                break;
            }
            int endPos = -1;
            for (int i = startPos + 1; i < typeName.length(); i++) {
                char c = typeName.charAt(i);
                if (c == '\\' && i + 1 < typeName.length()) {
                    i++;
                    value.append(unescapeEnumChar(typeName.charAt(i)));
                    continue;
                }
                if (c == '\'') {
                    if (i < typeName.length() - 2 && typeName.charAt(i + 1) == '\'') {
                        // Quote escape
                        value.append(c);
                        i++;
                        continue;
                    }
                    endPos = i;
                    break;
                }
                value.append(c);
            }
            if (endPos < 0) {
                break;
            }
            values.add(value.toString());
            pos = endPos + 1;
            value.setLength(0);
        }
        return values;
    }

    /**
     * The character a backslash escape of COLUMN_TYPE stands for ({@link #parseEnumValues}): the servers escape only a
     * backslash, NUL, line feed and carriage return.
     */
    private static char unescapeEnumChar(char escaped) {
        return switch (escaped) {
            case '0' -> '\0';
            case 'n' -> '\n';
            case 'r' -> '\r';
            default -> escaped;
        };
    }

    @NotNull
    @Override
    public MySQLDataSource getDataSource()
    {
        return getTable().getDataSource();
    }

    @NotNull
    @Property(viewable = true, editable = true, updatable = true, order = 20, listProvider = ColumnTypeNameListProvider.class)
    public String getFullTypeName() {
        return fullTypeName;
    }

    @Override
    public void setFullTypeName(@NotNull String fullTypeName) throws DBException {
        super.setFullTypeName(fullTypeName);
        this.fullTypeName = fullTypeName;
    }

    @NotNull
    @Override
    public String getTypeName()
    {
        return super.getTypeName();
    }

    public boolean isTypeSet() {
        return typeName.equalsIgnoreCase(MySQLConstants.TYPE_NAME_SET);
    }

    public boolean isTypeEnum() {
        return typeName.equalsIgnoreCase(MySQLConstants.TYPE_NAME_ENUM);
    }

    @Override
    public long getTypeModifiers() {
        return super.getTypeModifiers() | modifiers;
    }

    //@Property(viewable = true, editable = true, updatable = true, order = 40)
    @Override
    public long getMaxLength()
    {
        return super.getMaxLength();
    }

    @Nullable
    @Override
    //@Property(viewable = true, order = 41)
    public Integer getScale()
    {
        return super.getScale();
    }

    @Nullable
    @Override
    //@Property(viewable = true, order = 42)
    public Integer getPrecision()
    {
        return super.getPrecision();
    }

    @Property(viewable = true, editable = true, updatable = true, order = 50)
    @Override
    public boolean isRequired()
    {
        return super.isRequired();
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 51)
    public boolean isAutoGenerated()
    {
        return autoGenerated;
    }

    @Override
    public void setAutoGenerated(boolean autoGenerated) {
        if (autoGenerated) {
            extraInfo = (CommonUtils.notEmpty(extraInfo) + " " + MySQLConstants.EXTRA_AUTO_INCREMENT).trim();
        } else {
            if (extraInfo != null) {
                extraInfo = extraInfo.replace(MySQLConstants.EXTRA_AUTO_INCREMENT, " ").trim();
            }
        }
        super.setAutoGenerated(autoGenerated);
    }

    @Override
    public boolean isNumbering() {
        return isAutoGenerated();
    }

    @Override
    public boolean startNumbering(@NotNull KeyPlace place, boolean another) {
        if (another || place == KeyPlace.NONE || !AUTO_INCREMENT_TYPE.matcher(CommonUtils.notEmpty(getTypeName())).matches()) {
            return false;
        }
        setAutoGenerated(true);
        return true;
    }

    @Override
    public boolean isKeyNeededForNumbering() {
        // "there can be only one auto column and it must be defined as a key"
        return true;
    }

    @Override
    public boolean isValueNeeded(@NotNull DBCSession session) throws DBCException {
        // Without strict mode every row gets 0 or '', and a primary key holds only one of them
        return isRequired() && !isAutoGenerated() && !isGeneratedAlways() && getDefaultValue() == null
            && (keyType == KeyType.PRI || new MySQLSessionValueCheck(this, session, NullUse.LEFT_OUT).isStrict());
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 70)
    public String getDefaultValue()
    {
        return super.getDefaultValue();
    }

    /**
     * The condition of the CHECK in the definition of a MariaDB column, empty for none. Asks the server each time until it is set:
     * the list of the table's constraints doesn't say for sure which column one belongs to ({@link MySQLColumnCheck}).
     */
    @NotNull
    @Property(hidden = true, editable = true, updatable = true)
    public String getCheckCondition(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (newCheckCondition != null) {
            return newCheckCondition;
        }
        if (!isPersisted() || !getDataSource().isMariaDBServer() || !getDataSource().isServerVersionAtLeast(10, 2)) {
            return "";
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the CHECK of the column")) {
            MySQLColumnCheck check = MySQLColumnCheck.read(session, getTable().getContainer().getName(), getTable().getName(), getName());
            serverCheckCondition = check == null ? "" : check.getExpression();
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        return serverCheckCondition;
    }

    /**
     * Undoing the change sets what the server said. That leaves nothing set, or a later change of the column would write a CHECK
     * that is old by then.
     */
    public void setCheckCondition(@NotNull String checkCondition) {
        newCheckCondition = checkCondition.equals(serverCheckCondition) ? null : checkCondition;
    }

    /**
     * The condition that was set and is not on the server yet, null for none.
     */
    @Nullable
    public String getNewCheckCondition() {
        return newCheckCondition;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 71)
    public String getExtraInfo()
    {
        return extraInfo;
    }

    public void setExtraInfo(String extraInfo) {
        this.extraInfo = extraInfo;
    }

    boolean isInvisible() {
        return extraInfo != null && extraInfo.toUpperCase(Locale.ENGLISH).contains(MySQLConstants.EXTRA_INVISIBLE);
    }

    /**
     * MySQL marks its key in no other way, and knows it by the same: mysqldump leaves it out so too.
     */
    boolean isGeneratedInvisibleKey() {
        return isInvisible() && autoGenerated && getName().equals(MySQLConstants.GENERATED_INVISIBLE_KEY);
    }

    @Override
    public boolean isGeneratedAlways() {
        return extraInfo != null
            && extraInfo.toUpperCase(Locale.ENGLISH).replace(MySQLConstants.EXTRA_INFO_DEFAULT_GENERATED, "").contains("GENERATED");
    }

    /**
     * Empty for a generated column whose expression is not known (old MariaDB, a text that can't be restored).
     */
    @Nullable
    @Override
    public String getGenerationExpression(@NotNull DBRProgressMonitor monitor) {
        return isGeneratedAlways() ? CommonUtils.notEmpty(genExpression) : null;
    }

    @Override
    public boolean isGenerationStored(@NotNull DBRProgressMonitor monitor) {
        return isGeneratedAlways() && !extraInfo.toUpperCase(Locale.ENGLISH).contains(VIRTUAL);
    }

    @Override
    public void setGeneration(@NotNull String expression, boolean stored) {
        this.extraInfo = (stored ? "STORED" : VIRTUAL) + " GENERATED";
        this.genExpression = expression;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 72)
    public String getGenExpression() {
        return genExpression;
    }

    public void setGenExpression(String genExpression) {
        this.genExpression = genExpression;
    }

    @Override
    @Property(viewable = true, order = 60)
    public KeyType getKeyType()
    {
        return keyType;
    }

    public List<String> getEnumValues()
    {
        return enumValues;
    }

    @Property(viewable = false, editable = true, updatable = true, listProvider = CharsetListProvider.class, order = 81)
    public MySQLCharset getCharset()
    {
        return collation == null ? null : collation.getCharset();
    }

    /**
     * Takes the default collation of the character set, or the column's own one when it is the character set read from the
     * server: undoing a change sets only the character set back, and every later change of the column sends the collation.
     */
    public void setCharset(MySQLCharset charset)
    {
        if (charset != null && storedCollation != null && charset.getName().equals(storedCollation.getCharset().getName())) {
            this.collation = storedCollation;
        } else {
            this.collation = charset == null ? null : charset.getDefaultCollation();
        }
    }

    @Property(viewable = false, editable = true, updatable = true, listProvider = CollationListProvider.class, order = 82)
    public MySQLCollation getCollation()
    {
        return collation;
    }

    public void setCollation(MySQLCollation collation)
    {
        this.collation = collation;
    }

    /**
     * The name every server version understands as the same: {@code utf8mb3_general_ci}, also from one that says
     * {@code utf8_general_ci}.
     */
    @Nullable
    @Override
    public String getCollationName() {
        String name = collation == null ? null : collation.getName();
        return name != null && name.startsWith(CHARSET_UTF8 + "_") ? renameCharset(name, CHARSET_UTF8MB3) : name; //$NON-NLS-1$
    }

    /**
     * Takes a collation of another server. MySQL and MariaDB have some the other one lacks: then the default collation of
     * the same character set, so that the column can hold the same text. None when this server lacks the character set too.
     */
    @Override
    public void setCollationName(@Nullable String collationName) {
        MySQLCollation found = null;
        if (!CommonUtils.isEmpty(collationName)) {
            MySQLDataSource dataSource = getDataSource();
            // A collation's name starts with its character set
            String charsetName = collationName.split("_", 2)[0]; //$NON-NLS-1$
            String otherCharsetName = switch (charsetName) {
                case CHARSET_UTF8 -> CHARSET_UTF8MB3;
                case CHARSET_UTF8MB3 -> CHARSET_UTF8;
                default -> charsetName;
            };
            found = dataSource.getCollation(collationName);
            if (found == null) {
                found = dataSource.getCollation(renameCharset(collationName, otherCharsetName));
            }
            if (found == null) {
                MySQLCharset charset = dataSource.getCharset(charsetName);
                charset = charset == null ? dataSource.getCharset(otherCharsetName) : charset;
                found = charset == null ? null : charset.getDefaultCollation();
            }
        }
        this.collation = found;
    }

    @NotNull
    private static String renameCharset(@NotNull String collationName, @NotNull String charsetName) {
        int end = collationName.indexOf('_');
        return end == -1 ? collationName : charsetName + collationName.substring(end);
    }

    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getComment()
    {
        return comment;
    }

    @Override
    public void setDescription(@Nullable String description) {
        setComment(description);
    }

    public void setComment(String comment)
    {
        this.comment = comment;
    }

    @Nullable
    @Override
    public String getDescription() {
        return getComment();
    }

    @Override
    public int getAttributeGeometrySRID(DBRProgressMonitor monitor) {
        return srid != null ? srid : -1;
    }

    @Nullable
    @Override
    public String getAttributeGeometryType(DBRProgressMonitor monitor) {
        return MySQLUtils.isSpatialDataType(typeName) ? typeName : null;
    }

    @Nullable
    public Integer getSrid() {
        return srid;
    }

    public static class CharsetListProvider implements IPropertyValueListProvider<MySQLTableColumn> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLTableColumn object)
        {
            return object.getDataSource().getCharsets().toArray();
        }
    }

    public static class CollationListProvider implements IPropertyValueListProvider<MySQLTableColumn> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLTableColumn object)
        {
            if (object.getCharset() == null) {
                return new Object[0];
            } else {
                return object.getCharset().getCollations().toArray();
            }
        }
    }

    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return DBStructUtils.generateObjectDDL(monitor, this, options, false);
    }

}
