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
package com.seizia.chromite.tools.transfer.stream.exporter;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.parser.SQLIdentifierDetector;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.virtual.DBVEntityAttribute;
import com.seizia.chromite.tools.transfer.DTConstants;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.stream.IAppendableDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.tools.transfer.stream.UnreadValue;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.nio.file.Path;
import java.util.*;

/**
 * SQL Exporter
 *
 * 설계: "생성된 열 포함"({@link #PROP_INCLUDE_AUTO_GENERATED})이 꺼져 있으면(기본) 자동 생성 열과 함께 데이터베이스가 늘 값을 만드는 열
 * ({@code DBExecUtils.isGeneratedAlways}: 생성·계산 열, GENERATED ALWAYS identity, SQL Server IDENTITY·rowversion, Oracle 가상 열)도
 * 쓰지 않는다. 결과 메타데이터가 자동 생성으로 알리지 않는 열(Oracle 가상 열)도 빠져야 파일이 그대로 실행된다. 옵션을 켜면 사용자가 그 값을
 * 원하는 것(IDENTITY_INSERT, OVERRIDING SYSTEM VALUE를 더하는 이전 등)이므로 전처럼 모두 쓴다. 여기서 빼면 내보내기에서 값이 사라진다.
 * SQL 생성 메뉴는 실행할 글을 만들므로 그런 열을 늘 뺀다(그쪽 옵션은 "빼기"다).
 * 쿼리가 테이블 하나를 읽지 않으면(조인, 하위 쿼리, GROUP BY, UNION) 옵션이 꺼져 있어도 쓴다: INSERT의 테이블 이름은 지어낸 자리 이름이라 그
 * 테이블에서 서버가 만드는 열이 아니고, 빼면 값이 말없이 사라진다.
 * INSERT의 테이블이 쿼리가 읽은 그 테이블이면 별칭이 아니라 테이블 열의 이름을 쓴다. 별칭이 다른 열의 이름이면({@code SELECT a AS b, b AS a})
 * 값이 말없이 바뀌어 들어간다. 그 밖에는(식, 지어낸 테이블, 사용자가 적은 다른 테이블) 별칭이 결과의 열 이름이다.
 * 원본의 방언이 여러 행을 INSERT ALL로 넣거나(Oracle) 받지 않는다고 하면(Firebird, SAP HANA, Sybase, Netezza) 문장당 행 수를 따르지 않고 행마다 문장 하나를 쓴다. INSERT ALL을 대신 쓰지 않는 것은
 * 그 문장의 모든 행이 시퀀스 값 하나를 함께 써서, 뺀 identity 키가 겹치기 때문이다(ORA-00001). 아무 말도 하지 않는 방언에는 설정을 따른다: 받는 DB도 있고,
 * 행마다 문장 하나면 문장마다 작업이나 새 버전을 만드는 DB(Hive, Doris)에서 파일이 끝까지 실행되지 않을 수 있다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 옵션이 꺼져 있으면 데이터베이스가 만드는 열도 뺌. 결과 메타데이터가 Oracle 가상 열을 자동 생성으로 알리지 않아 기본
 *   설정의 내보내기가 ORA-54013으로 실패했다. 옵션을 켜면 전과 같음 (결함 463, docs/chromite/swing-result-generate-sql.md "데이터베이스가 만드는 열")
 * - 2026-12-27 Chromite: LOB 값을 쓰다 난 오류를 로그로만 남기지 않고 내보내기의 오류로 냄. 값이 빠진 INSERT 문장이 성공한 파일에 남았다
 *   (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 * - 2026-12-28 Chromite: 여러 행을 INSERT ALL로 넣는 방언(Oracle)에는 행마다 INSERT 하나를 씀. 기본 설정의 파일이 실행되지 않았다
 *   (작업 1065, docs/chromite/swing-data-transfer.md "SQL 내보내기의 문장당 행 수")
 * - 2026-12-28 Chromite: 쓰지 않는 열의 LOB 값도 놓음 (작업 1016, docs/chromite/model-fixes.md "내보내기가 LOB 값을 놓는 때")
 * - 2026-12-28 Chromite: 쓰지 않는 열을 알림({@link #isColumnWritten}): 파일에 없는 가상 열의 오류를 세지 않는다 (작업 1026,
 *   docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-29 Chromite: 가져온 행에 값으로 든 가상 열도 뺌. 그 열은 계산하는 열이 아니라 보통 열로 온다 (작업 1085,
 *   docs/chromite/swing-data-transfer.md "가져온 행 내보내기")
 * - 2026-12-29 Chromite: 드라이버가 테이블을 알리지 않는 DB(SQL Server, Oracle)에서도 서버가 만드는 열과 ROWID를 뺌({@link #usesTableColumns}).
 *   여러 테이블을 읽는 쿼리에서는 서버가 만드는 열도 씀 (작업 1169, docs/chromite/swing-data-transfer.md "SQL 내보내기가 빼는 열")
 * - 2026-12-29 Chromite: 별칭 대신 테이블 열의 이름을 씀({@link #getColumnName}). 드라이버마다 달랐고, 이름을 바꿔 읽은 두 열의 값이 서로
 *   바뀌어 들어갔다 (작업 1182, docs/chromite/swing-data-transfer.md "SQL 내보내기의 열 이름")
 * - 2026-12-29 Chromite: 읽지 않은 값의 자리에 화면의 글 대신 주석을 씀 (작업 1190, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 Chromite: 여러 행을 받지 않는다고 하는 방언에도 행마다 INSERT 하나를 씀. 기본 설정의 파일이 실행되지 않는다 (작업 1075,
 *   docs/chromite/swing-data-transfer.md "SQL 내보내기의 문장당 행 수")
 * - 2026-12-29 Chromite: 키워드 UPDATE OR(Firebird의 UPDATE OR INSERT)도 행마다 문장 하나를 씀 (작업 1240, 같은 문서 "SQL 내보내기의 문장당 행 수")
 */
public class DataExporterSQL extends StreamExporterAbstract implements IAppendableDataExporter {

    public static final String PROP_INCLUDE_AUTO_GENERATED = "includeAutoGenerated";
    public static final String PROP_OMIT_SCHEMA = "omitSchema";
    public static final String PROP_ROWS_IN_STATEMENT = "rowsInStatement";
    public static final String PROP_DATA_NATIVE_FORMAT = "nativeFormat";
    public static final String PROP_USER_TABLE_NAME = "userTableName";
    public static final char STRING_QUOTE = '\'';
    public static final String PROP_LINE_BEFORE_ROWS = "lineBeforeRows";
    public static final String PROP_KEYWORD_CASE = "keywordCase";
    public static final String PROP_IDENTIFIER_CASE = "identifierCase";
    public static final String PROP_UPSERT = "upsertKeyword";
    public static final String PROP_ON_CONFLICT = "insertOnConflict";
    public static final String CASE_AS_IS = "as is";
    public static final String CASE_LOWER = "lower";

    private boolean includeAutoGenerated;
    private String rowDelimiter;
    private boolean omitSchema;
    private int rowsInStatement;
    private boolean useNativeDataFormat = true;
    private boolean lineBeforeRows = true;
    private String tableName;
    // False for a query of several tables: the name in the INSERT is made up
    private boolean insertsIntoSourceTable;
    // The INSERT has the columns of that table, not those of another one that the user named
    private boolean writesTableColumnNames;
    // Positions of the result columns whose table column was there before
    private final BitSet repeatedColumns = new BitSet();
    private DBDAttributeBinding[] columns;
    private boolean oneLineEntry;
    private String userTableName;

    private final String KEYWORD_INSERT_INTO = "INSERT INTO";
    private final String KEYWORD_VALUES = "VALUES";
    private final String KEYWORD_INTO = "INTO";
    private final static String KEYWORD_INSERT_ALL = "INSERT ALL";
    private final String KEYWORD_SELECT_FROM_DUAL = "SELECT 1 FROM DUAL";
    private final static String KEYWORD_UPDATE_OR = "UPDATE OR";
    private final static String KEYWORD_UPSERT_INTO = "UPSERT INTO";
    private final static String KEYWORD_REPLACE_INTO = "REPLACE INTO";
    private final static String KEYWORD_DUPLICATE_KEY = "ON DUPLICATE KEY UPDATE";
    private final static String KEYWORD_ON_CONFLICT = "ON CONFLICT";

    private DBPIdentifierCase identifierCase;
    private DBPIdentifierCase columnsAndTableNamesCase;
    private static String onConflictExpression;

    private transient StringBuilder sqlBuffer = new StringBuilder(100);
    private transient long rowCount;
    private SQLDialect dialect;

    enum InsertKeyword {
        INSERT("INSERT"),
        INSERT_ALL(KEYWORD_INSERT_ALL),
        UPDATE(KEYWORD_UPDATE_OR),
        UPSERT(KEYWORD_UPSERT_INTO),
        REPLACE(KEYWORD_REPLACE_INTO),
        ON_DUPLICATE(KEYWORD_DUPLICATE_KEY),
        ON_CONFLICT(KEYWORD_ON_CONFLICT);
        private String value;
        InsertKeyword(String v) {
            this.value = v;
        }
        public String value() {
            return value;
        }
        public static InsertKeyword fromValue(String v) {
            for (InsertKeyword s : InsertKeyword.values()) {
                if (s.value.equals(v)) {
                    return s;
                }
            }
            return INSERT;
        }
    }

    private InsertKeyword insertKeyword;

    private boolean isSkipColumn(DBDAttributeBinding attr) {
        return attr.isPseudoAttribute() ||
            (!includeAutoGenerated && insertsIntoSourceTable && (attr.isAutoGenerated() || DBExecUtils.isGeneratedAlways(attr))) ||
            // Rows fetched earlier have the value of a virtual column in a column of their own
            attr instanceof DBDAttributeBindingCustom || attr.getEntityAttribute() instanceof DBVEntityAttribute column && column.isCustom() ||
            attr instanceof DBDAttributeBindingMeta && repeatedColumns.get(attr.getOrdinalPosition());
    }

    /**
     * The name of a column in the INSERT, in quotes if they are needed.
     */
    @NotNull
    private String getColumnName(@NotNull DBPDataSource dataSource, @NotNull DBDAttributeBinding column) {
        if (!(column instanceof DBDAttributeBindingMeta)) {
            return DBUtils.getQuotedIdentifier(column);
        }
        return writesTableColumnNames && column.getEntityAttribute() != null
            ? DBUtils.getQuotedIdentifier(dataSource, column.getEntityAttribute())
            : dataSource.getSQLDialect().getQuotedObjectName(column.getLabel());
    }

    /**
     * An INSERT can't name a column twice. Both have the same value: that of one column of one row.
     */
    private void findRepeatedColumns() {
        repeatedColumns.clear();
        if (writesTableColumnNames) {
            Set<DBSEntityAttribute> written = new HashSet<>();
            for (DBDAttributeBinding column : columns) {
                if (column instanceof DBDAttributeBindingMeta && column.getEntityAttribute() != null
                    && !written.add(column.getEntityAttribute())
                ) {
                    repeatedColumns.set(column.getOrdinalPosition());
                }
            }
        }
    }

    @Override
    public boolean isColumnWritten(@NotNull DBDAttributeBinding column) {
        return !isSkipColumn(column);
    }

    @Override
    public boolean usesTableColumns() {
        return true;
    }

    @Override
    public boolean writesUnreadValues() {
        return true;
    }

    @Override
    public void init(IStreamDataExporterSite site) throws DBException {
        super.init(site);

        Map<String, Object> properties = site.getProperties();

        if (properties.containsKey(PROP_INCLUDE_AUTO_GENERATED)) {
            includeAutoGenerated = CommonUtils.toBoolean(properties.get(PROP_INCLUDE_AUTO_GENERATED));
        }
        if (properties.containsKey(PROP_OMIT_SCHEMA)) {
            omitSchema = CommonUtils.toBoolean(properties.get(PROP_OMIT_SCHEMA));
        }
        rowsInStatement = Math.max(1, CommonUtils.toInt(properties.get(PROP_ROWS_IN_STATEMENT)));
        userTableName = CommonUtils.toString(properties.get(PROP_USER_TABLE_NAME));
        useNativeDataFormat = CommonUtils.toBoolean(properties.get(PROP_DATA_NATIVE_FORMAT));
        lineBeforeRows = CommonUtils.toBoolean(properties.get(PROP_LINE_BEFORE_ROWS));
        rowDelimiter = GeneralUtils.getDefaultLineSeparator();
        dialect = SQLUtils.getDialectFromObject(site.getSource());

        String keywordCase = CommonUtils.toString(properties.get(PROP_KEYWORD_CASE));
        if (keywordCase.equals(CASE_LOWER)) {
            identifierCase = DBPIdentifierCase.LOWER;
        } else {
            identifierCase = DBPIdentifierCase.UPPER;
        }

        String identifierCaseProp = CommonUtils.toString(properties.get(PROP_IDENTIFIER_CASE));
        if (identifierCaseProp.equals(CASE_AS_IS)) {
            columnsAndTableNamesCase = DBPIdentifierCase.MIXED;
        } else if (identifierCaseProp.equals(CASE_LOWER)) {
            columnsAndTableNamesCase = DBPIdentifierCase.LOWER;
        } else {
            columnsAndTableNamesCase = DBPIdentifierCase.UPPER;
        }

        insertKeyword = InsertKeyword.fromValue(CommonUtils.toString(properties.get(PROP_UPSERT)));
        SQLDialect.MultiValueInsertMode multiRowMode = dialect.getDefaultMultiValueInsertMode();
        if (insertKeyword == InsertKeyword.UPDATE
            || insertKeyword == InsertKeyword.INSERT && (multiRowMode == SQLDialect.MultiValueInsertMode.INSERT_ALL
            || multiRowMode == SQLDialect.MultiValueInsertMode.SINGLE_ROW)) {
            // The source's database takes several rows another way than after VALUES, or not at all. A dialect that says nothing
            // (NOT_SUPPORTED) may take them. The other keywords are chosen for the database that reads the file, which may be
            // another one: UPDATE OR INSERT is Firebird's, which takes one row
            rowsInStatement = 1;
        }
        onConflictExpression = CommonUtils.toString(properties.get(PROP_ON_CONFLICT));
    }

    @Override
    public void exportHeader(DBCSession session) {
        if (useNativeDataFormat) {
            if (session instanceof DBDFormatSettingsExt) {
                ((DBDFormatSettingsExt) session).setUseNativeDateTimeFormat(true);
            }
        }
        columns = getSite().getAttributes();
        DBPNamedObject source = getSite().getSource();
        String queryTableName = source instanceof SQLQueryContainer query ?
            DTUtils.getTableNameFromQueryContainer(session.getDataSource(), query) : null;
        insertsIntoSourceTable = !(source instanceof SQLQueryContainer) || !CommonUtils.isEmpty(queryTableName);
        writesTableColumnNames = insertsIntoSourceTable &&
            (CommonUtils.isEmpty(userTableName) || queryTableName == null || isSameTable(session.getDataSource(), userTableName, queryTableName));
        findRepeatedColumns();
        if (CommonUtils.isNotEmpty(userTableName)) {
            // We will use custom table name in this case. As is.
            tableName = userTableName;
        } else if (source instanceof SQLQueryContainer query) {
            tableName = insertsIntoSourceTable ? queryTableName : DTUtils.getTargetContainersNameFromQuery(query);
        } else {
            tableName = DTUtils.getTableName(session.getDataSource(), source, omitSchema);
        }
        if (CommonUtils.isEmpty(tableName)) {
            tableName = DTConstants.DEFAULT_TABLE_NAME_EXPORT;
        }

        rowCount = 0;
    }

    /**
     * @param userName  maybe with a schema
     * @param tableName without a schema
     */
    private static boolean isSameTable(@NotNull DBPDataSource dataSource, @NotNull String userName, @NotNull String tableName) {
        String[] nameParts = new SQLIdentifierDetector(dataSource.getSQLDialect()).splitIdentifier(userName);
        return nameParts.length > 0 && DBUtils.getUnQuotedIdentifier(dataSource, nameParts[nameParts.length - 1])
            .equalsIgnoreCase(DBUtils.getUnQuotedIdentifier(dataSource, tableName));
    }

    private String transformTableNameCase(DBPDataSource dataSource, String tableIdentifier) {
        if (!columnsAndTableNamesCase.equals(DBPIdentifierCase.MIXED)) {
            SQLIdentifierDetector identifierDetector = new SQLIdentifierDetector(SQLUtils.getDialectFromDataSource(dataSource));
            String[] mayBeQualifiedNameParts = Arrays.stream(identifierDetector.splitIdentifier(tableIdentifier))
                    .map(name -> transformIdentifierCase(dataSource, name))
                    .toArray(String[]::new);
            return DBUtils.getFullyQualifiedName(dataSource, mayBeQualifiedNameParts);
        } else {
            return tableIdentifier;
        }
    }

    private String transformIdentifierCase(DBPDataSource dataSource, String identifier) {
        return DBUtils.isQuotedIdentifier(dataSource, identifier) ? identifier : columnsAndTableNamesCase.transform(identifier);
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row) throws DBException, IOException {
        PrintWriter out = getWriter();
        oneLineEntry = rowsInStatement == 1;
        int columnsSize = columns.length;
        boolean firstRow = false;
        if (insertKeyword == InsertKeyword.INSERT_ALL) {
            sqlBuffer.append(identifierCase.transform(KEYWORD_INSERT_ALL));
        }
        if (oneLineEntry || insertKeyword == InsertKeyword.INSERT_ALL || rowCount % rowsInStatement == 0) {
            sqlBuffer.setLength(0);
            if (rowCount > 0) {
                //if (insertMode == SQLDialect.MultiValueInsertMode.PLAIN) {
                //    sqlBuffer.append(");");
                if (!oneLineEntry && insertKeyword != InsertKeyword.INSERT_ALL) {
                    if (!CommonUtils.isEmpty(onConflictExpression)) {
                        addOnConflictExpression(out);
                    }
                    sqlBuffer.append(";");
                } else if (insertKeyword == InsertKeyword.INSERT_ALL && rowCount % rowsInStatement == 0) {
                    sqlBuffer.append(rowDelimiter).append(identifierCase.transform(KEYWORD_SELECT_FROM_DUAL)).append(";");
                }
                if (lineBeforeRows) {
                    sqlBuffer.append(rowDelimiter);
                }
            }
            switch (insertKeyword) {
                case UPDATE:
                    sqlBuffer.append(identifierCase.transform(KEYWORD_UPDATE_OR)).append(" ").append(identifierCase.transform(KEYWORD_INSERT_INTO));
                    break;
                case UPSERT:
                    sqlBuffer.append(identifierCase.transform(KEYWORD_UPSERT_INTO));
                    break;
                case REPLACE:
                    sqlBuffer.append(identifierCase.transform(KEYWORD_REPLACE_INTO));
                    break;
                default:
                    if (insertKeyword == InsertKeyword.INSERT_ALL) {
                        if (rowCount % rowsInStatement == 0) {
                            sqlBuffer.append(identifierCase.transform(KEYWORD_INSERT_ALL)).append("\n");
                        }
                        sqlBuffer.append("\t").append(identifierCase.transform(KEYWORD_INTO));
                    } else {
                        sqlBuffer.append(identifierCase.transform(KEYWORD_INSERT_INTO));
                    }
            }
            sqlBuffer.append(" ").append(transformTableNameCase(session.getDataSource(), tableName)).append(" (");
            boolean hasColumn = false;
            for (DBDAttributeBinding column : columns) {
                if (isSkipColumn(column)) {
                    continue;
                }
                if (hasColumn) {
                    sqlBuffer.append(',');
                }
                hasColumn = true;
                sqlBuffer.append(transformIdentifierCase(session.getDataSource(), getColumnName(session.getDataSource(), column)));
            }
            sqlBuffer.append(") ");
            sqlBuffer.append(identifierCase.transform(KEYWORD_VALUES));
            if (oneLineEntry || insertKeyword == InsertKeyword.INSERT_ALL) {
                sqlBuffer.append(" (");
            }
            if (rowsInStatement > 1 && lineBeforeRows && insertKeyword != InsertKeyword.INSERT_ALL) {
                sqlBuffer.append(rowDelimiter);
            }
            out.write(sqlBuffer.toString());
            firstRow = true;
        }
        if (!oneLineEntry && !firstRow) {
            out.write(",");
            if (lineBeforeRows) {
                out.write(rowDelimiter);
            }
        }
        if (!oneLineEntry && insertKeyword != InsertKeyword.INSERT_ALL) {
            if (lineBeforeRows) {
                out.write("\t");
            }
            out.write(" (");
        }
        rowCount++;
        boolean hasValue = false;
        for (int i = 0; i < columnsSize; i++) {
            DBDAttributeBinding column = columns[i];
            if (isSkipColumn(column)) {
                if (row[i] instanceof DBDContent content) {
                    DTUtils.closeContents(resultSet, content);
                }
                continue;
            }

            if (hasValue) {
                out.write(',');
            }
            hasValue = true;
            Object value = row[i];

            if (DBUtils.isNullValue(value)) {
                // just skip it
                out.write(SQLConstants.NULL_VALUE);
            } else if (value instanceof UnreadValue unread) {
                out.write(UnreadValue.toSQLComment(column.getFullTypeName(), unread.text()));
            } else if (row[i] instanceof DBDContent) {
                DBDContent content = (DBDContent) row[i];
                try {
                    if (column.getValueHandler() instanceof DBDContentValueHandler) {
                        ((DBDContentValueHandler) column.getValueHandler()).writeStreamValue(session.getProgressMonitor(), session.getDataSource(), column, content, out);
                    } else {
                        // Content
                        // Inline textual content and handle binaries in some special way
                        DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                        if (cs != null) {
                            if (ContentUtils.isTextContent(content)) {
                                try (Reader contentReader = cs.getContentReader()) {
                                    writeStringValue(contentReader);
                                }
                            } else {
                                getSite().writeBinaryData(cs);
                            }
                        }
                    }
                } finally {
                    DTUtils.closeContents(resultSet, content);
                }
            } else if (value instanceof File) {
                out.write("@");
                out.write(((File) value).getAbsolutePath());
            } else if (value instanceof Path) {
                out.write("@");
                out.write(value.toString());
            } else {
                // If we have disabled "Native Date/Time format" option then we
                // use UI format + enquote value
                boolean needQuotes = false;
                DBDDisplayFormat displayFormat = DBDDisplayFormat.NATIVE;
                if (!useNativeDataFormat && column.getDataKind() == DBPDataKind.DATETIME) {
                    displayFormat = DBDDisplayFormat.UI;
                    needQuotes = true;
                }
                String sqlValue = SQLUtils.convertValueToSQL(
                    session.getDataSource(),
                    column,
                    column.getValueHandler(),
                    row[i],
                    displayFormat,
                    false);
                if (needQuotes) out.write('\'');
                out.write(sqlValue);
                if (needQuotes) out.write('\'');
            }
        }
        //if (insertMode != SQLDialect.MultiValueInsertMode.PLAIN) {
            out.write(")");
        //}
        if (!CommonUtils.isEmpty(onConflictExpression) && oneLineEntry) {
            addOnConflictExpression(out);
        }
        if (oneLineEntry) {
            out.write(";");
        }
    }

    private void addOnConflictExpression(PrintWriter out) {
        if (insertKeyword == InsertKeyword.ON_CONFLICT) {
            out.write(" " + identifierCase.transform(KEYWORD_ON_CONFLICT) + " " + onConflictExpression);
        } else if (insertKeyword == InsertKeyword.ON_DUPLICATE) {
            out.write(" " + identifierCase.transform(KEYWORD_DUPLICATE_KEY) + " " + onConflictExpression);
        } else if (insertKeyword == InsertKeyword.INSERT) {
            // Option for people who want to write this expression entirely on their own
            out.write(" " + onConflictExpression);
        }
    }

    @Override
    public void exportFooter(DBRProgressMonitor monitor) {
        PrintWriter out = getWriter();
        if (rowCount > 0) {
        	if (insertKeyword == InsertKeyword.INSERT_ALL) {
                out.write(rowDelimiter + identifierCase.transform(KEYWORD_SELECT_FROM_DUAL) + ";");
            } else if (!oneLineEntry) {
                if (CommonUtils.isNotEmpty(onConflictExpression)) {
                    addOnConflictExpression(out);
                }
                out.write(";");
                out.write(rowDelimiter);
            } else {
                out.write(rowDelimiter);
            }
        }
    }

    private void writeStringValue(String value) {
        PrintWriter out = getWriter();
        out.write(STRING_QUOTE);
        if (dialect != null) {
            out.write(dialect.escapeString(value));
        } else {
            out.write(value);
        }
        out.write(STRING_QUOTE);
    }

    private void writeStringValue(Reader reader) throws IOException {
        try {
            PrintWriter out = getWriter();
            out.write(STRING_QUOTE);
            // Copy reader
            char buffer[] = new char[2000];
            for (; ; ) {
                int count = reader.read(buffer);
                if (count <= 0) {
                    break;
                }
                if (dialect != null) {
                    out.write(dialect.escapeString(String.valueOf(buffer, 0, count)));
                } else {
                    out.write(buffer, 0, count);
                }
            }
            out.write(STRING_QUOTE);
        } finally {
            ContentUtils.close(reader);
        }
    }
    
    @Override
    public void importData(@NotNull IStreamDataExporterSite site) {
    	// This method is called before this.init().
    	// No pre-initialization process is needed.
    }
    
    @Override
    public boolean shouldTruncateOutputFileBeforeExport() {
        return false;
    }
}
