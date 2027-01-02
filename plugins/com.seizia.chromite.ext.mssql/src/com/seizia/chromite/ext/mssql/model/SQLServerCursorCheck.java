/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import org.jkiss.code.NotNull;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Tells whether a statement names a table with a clustered columnstore index: the server opens no cursor on it.
 *
 * 설계:
 * <ul>
 *     <li>커서를 열어 보고 오류(35370)가 나면 다시 읽는 방법은 쓰지 않는다. {@code XACT_ABORT ON}이면 그 오류가 사용자의 트랜잭션을 되돌린다.
 *     그래서 문장을 보내기 전에 카탈로그에 묻는다. 문장은 늘 한 번만 보낸다.</li>
 *     <li>서버는 문장에 직접 적힌 테이블과 동의어만 거절한다. 뷰와 함수, 프로시저 안의 테이블은 괜찮다. 그래서 글에 적힌 이름만 보면 된다.
 *     어느 이름이 테이블인지는 가리지 않으므로 파서가 모르는 문장에도 맞는다. 열의 이름이 우연히 같으면 커서 없이 읽을 뿐이고 행은 같다.</li>
 *     <li>사용자의 세션에서, 열린 트랜잭션 안에서 묻는다. 그래서 다른 세션의 끝나지 않은 DDL을 기다리지 않고({@code NOLOCK},
 *     {@code LOCK_TIMEOUT 0}), 오류가 트랜잭션을 되돌리지 않게 한다({@code XACT_ABORT OFF}, {@code TRY}). 이 설정은
 *     {@code sp_executesql} 안에서만 바꾼다. 거기서 나올 때 서버가 사용자의 값으로 되돌린다.</li>
 *     <li>다른 데이터베이스에는 그 이름이 세 부분 이름의 앞에 적혀 있을 때만 묻는다. 그 데이터베이스는 문장도 어차피 연다.</li>
 *     <li>다른 데이터베이스의 테이블을 가리키는 동의어는 그 데이터베이스에 묻지 않고 거절되는 것으로 본다. 연결된 서버의 테이블은 보지 않는다.</li>
 *     <li>답을 얻지 못하면 커서로 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1466, docs/chromite/model-fixes.md "columnstore 테이블의 이어 읽기")
 */
final class SQLServerCursorCheck {

    private static final Log log = Log.getLog(SQLServerCursorCheck.class);

    private static final String NAME_PART =
        "(?:\\[[^\\]]*+(?:\\]\\][^\\]]*+)*+\\]|\"[^\"]*+(?:\"\"[^\"]*+)*+\"|[\\p{L}_#][\\p{L}\\p{M}\\p{N}_@#$]*+)"; //$NON-NLS-1$
    private static final Pattern NAME_PART_OR_DOT = Pattern.compile(NAME_PART + "|\\."); //$NON-NLS-1$
    // Comments and strings are matched only to pass over them
    private static final Pattern NAME = Pattern.compile(
        "--[^\\r\\n]*+|/\\*(?s:.*?)\\*/|'[^']*+'|(?<name>" + NAME_PART + "(?:\\s*+\\.\\s*+(?:" + NAME_PART + ")?+)*+)"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // Generated texts can have any number of names, and the query must stay small
    private static final int MAX_NAMES = 1000;

    private final Set<String> names = new LinkedHashSet<>();
    private final Set<String> tempTables = new LinkedHashSet<>();
    private final Map<String, Set<String>> namesByDatabase = new LinkedHashMap<>();

    private SQLServerCursorCheck(@NotNull String text) {
        Matcher matcher = NAME.matcher(text);
        while (matcher.find()) {
            String name = matcher.group("name"); //$NON-NLS-1$
            if (name != null) {
                addName(splitName(name));
            }
        }
    }

    /**
     * Whether the server refuses a cursor for the statement; false when the catalog can't be read.
     */
    static boolean isRefused(@NotNull JDBCSession session, @NotNull SQLServerDataSource dataSource, @NotNull String text) {
        SQLServerCursorCheck check = new SQLServerCursorCheck(text);
        int count = check.names.size() + check.tempTables.size();
        if (count == 0 || count > MAX_NAMES) {
            return false;
        }
        boolean logging = session.isLoggingEnabled();
        // Not a statement of the user
        session.enableLogging(false);
        try (
            JDBCStatement statement = session.createStatement();
            // No names of other databases in a statement on Azure SQL Database
            JDBCResultSet result = statement.executeQuery(check.getQuery(!dataSource.isAzureDatabaseServer()))
        ) {
            return result.next() && result.getInt(1) == 1;
        } catch (SQLException e) {
            log.debug("Can't look for columnstore tables of the statement", e); //$NON-NLS-1$
            return false;
        } finally {
            session.enableLogging(logging);
        }
    }

    private void addName(@NotNull List<String> parts) {
        String name = parts.getLast();
        // Four parts: a table of a linked server, or a column of a table that stands in the text by itself too
        if (name.isEmpty() || parts.size() > 3) {
            return;
        }
        if (name.startsWith("#")) { //$NON-NLS-1$
            tempTables.add(name);
            return;
        }
        names.add(name);
        if (parts.size() == 3 && !parts.getFirst().isEmpty()) {
            namesByDatabase.computeIfAbsent(parts.getFirst(), database -> new LinkedHashSet<>()).add(name);
        }
    }

    /**
     * The parts of a name as the catalog has them; a part left out (db..name) is empty.
     */
    @NotNull
    private static List<String> splitName(@NotNull String name) {
        List<String> parts = new ArrayList<>();
        String part = ""; //$NON-NLS-1$
        Matcher matcher = NAME_PART_OR_DOT.matcher(name);
        while (matcher.find()) {
            String token = matcher.group();
            switch (token.charAt(0)) {
                case '.' -> {
                    parts.add(part);
                    part = ""; //$NON-NLS-1$
                }
                case '[' -> part = token.substring(1, token.length() - 1).replace("]]", "]"); //$NON-NLS-1$ //$NON-NLS-2$
                case '"' -> part = token.substring(1, token.length() - 1).replace("\"\"", "\""); //$NON-NLS-1$ //$NON-NLS-2$
                default -> part = token;
            }
        }
        parts.add(part);
        return parts;
    }

    /**
     * One row with 1 when a cursor is refused. All in one batch, a round trip is the larger part of its time.
     */
    @NotNull
    private String getQuery(boolean otherDatabases) {
        StringBuilder batch = new StringBuilder("""
            SET XACT_ABORT OFF; SET LOCK_TIMEOUT 0; SET ROWCOUNT 0;
            DECLARE @refused int = 0;
            BEGIN TRY
            """);
        if (!names.isEmpty()) {
            batch.append(getTablesCheck("", names)); //$NON-NLS-1$
        }
        if (!tempTables.isEmpty()) {
            // The catalog has the name of a local temporary table with a suffix, so the server finds it by the name in the text
            batch.append("IF EXISTS (SELECT 1 FROM tempdb.sys.indexes WITH (NOLOCK) WHERE type = 5 AND object_id IN (")
                .append(tempTables.stream()
                    .map(name -> "OBJECT_ID(" + quoteString("tempdb.." + quoteName(name)) + ")")
                    .collect(Collectors.joining(", ")))
                .append(")) SET @refused = 1;\n");
        }
        if (otherDatabases) {
            // A batch of its own: the server compiles it only after the test for the access
            namesByDatabase.forEach((database, tables) -> batch
                .append("IF @refused = 0 AND HAS_DBACCESS(").append(quoteString(database)).append(") = 1 EXEC sys.sp_executesql ")
                .append(quoteString(getTablesCheck(quoteName(database) + ".", tables)))
                .append(", N'@refused int OUTPUT', @refused OUTPUT;\n"));
        }
        batch.append("""
            END TRY
            BEGIN CATCH
            SET @refused = 0;
            END CATCH;
            SELECT @refused""");
        return "EXEC sys.sp_executesql " + quoteString(batch.toString());
    }

    /**
     * Looks for tables with a clustered columnstore index, and synonyms of such tables, among the names.
     *
     * @param prefix the database before the catalog views, empty for the current one
     */
    @NotNull
    private static String getTablesCheck(@NotNull String prefix, @NotNull Collection<String> names) {
        String list = names.stream().map(SQLServerCursorCheck::quoteString).collect(Collectors.joining(", "));
        String tables = "SELECT 1 FROM " + prefix + "sys.objects o WITH (NOLOCK) JOIN " + prefix + "sys.indexes i WITH (NOLOCK)" +
            " ON i.object_id = o.object_id WHERE i.type = 5 AND o.name ";
        return "IF EXISTS (" + tables + "IN (" + list + "))\n" +
            "OR EXISTS (SELECT 1 FROM " + prefix + "sys.synonyms s WITH (NOLOCK) WHERE s.name IN (" + list + ")\n" +
            "AND PARSENAME(s.base_object_name, 4) IS NULL AND (PARSENAME(s.base_object_name, 3) IS NOT NULL\n" +
            "OR EXISTS (" + tables + "= PARSENAME(s.base_object_name, 1))))\n" +
            "SET @refused = 1;\n";
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "[" + name.replace("]", "]]") + "]"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    @NotNull
    private static String quoteString(@NotNull String value) {
        return "N'" + value.replace("'", "''") + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }
}
