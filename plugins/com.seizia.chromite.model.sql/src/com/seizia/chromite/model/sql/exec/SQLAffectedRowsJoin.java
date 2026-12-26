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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsQuery.Name;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsQuery.Target;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Key;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.update.Update;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * An UPDATE or DELETE whose rows are found through other tables, and the WITH before such a statement or before a plain one.
 *
 * 설계:
 * <ul>
 *     <li>바뀌는 행은 조인한 행이 아니라 짝이 하나라도 있는 대상 테이블의 행이다. 그래서 대상 테이블을 읽으며 사용자의 FROM과 WHERE를 글 그대로
 *     {@code EXISTS} 안에 넣는다. 짝이 여럿이어도 한 번만 세고, 바깥에는 대상 테이블 하나뿐이라 열 이름과 {@code *}의 뜻이 조인이 없는 문장과 같다.</li>
 *     <li>대상이 FROM 밖에 있으면(PostgreSQL, SQLite, Oracle, FROM에 대상이 없는 SQL Server 문장) EXISTS 안의 조건이 바깥의 대상을 그대로 본다. 키가
 *     필요 없다. 두 쪽에 다 있는 이름을 한정자 없이 쓰면 뜻이 달라질 수 있지만, 그런 문장은 서버가 모호하다고 거절한다.</li>
 *     <li>대상이 FROM 안에 있으면(SQL Server, MariaDB, MySQL) 안쪽의 대상과 바깥의 대상을 NULL이 없는 유니크 키로 잇는다. 외부 조인이 NULL로 채운 행은 여기서
 *     빠진다. 양쪽이 같은 열이라 비교 규칙(데이터 정렬, 끝의 공백)도 유니크 인덱스의 규칙과 같다. 그런 키가 없으면 세지 않는다
 *     (다른 것은 {@link SQLUndoTable#isEqualOnlyToItself}).</li>
 *     <li>어느 것이 대상인지는 서버의 규칙대로 정한다. SQL Server는 별칭이 테이블 이름보다 먼저고, 이름이 같지 않아도 같은 테이블이면 그 참조를 바꾼다.
 *     MySQL은 SET의 한정자가 정하고, 한정자가 없으면 서버에 열을 물어 한 테이블에만 있을 때만 받는다. 확실하지 않으면 거절한다.</li>
 *     <li>읽는 규칙은 조인이 없는 문장과 하나다({@link SQLAffectedRowsQuery.Reader}). ON, 파생 테이블, WITH의 부분에 WHERE의 규칙을 그대로 적용한다.</li>
 *     <li>파서가 이 문장들을 모두 읽지는 못한다(T-SQL {@code DELETE FROM a FROM …}). 그래서 조각을 {@code SELECT}와 단순한 {@code UPDATE}로
 *     다시 묶어 읽혀 토큰으로 읽은 것과 견준다. 조각은 모두 사용자의 글이고, 문장의 모든 토큰이 어느 조각엔가 든다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 765, docs/chromite/undo-script.md "조인")
 */
final class SQLAffectedRowsJoin {

    private static final Log log = Log.getLog(SQLAffectedRowsJoin.class);

    // Those whose servers were asked what each form does
    private static final String SQLSERVER = "sqlserver";
    private static final String POSTGRESQL = "postgresql";
    private static final String ORACLE = "oracle";
    private static final String MYSQL = "mysql";
    private static final String SQLITE = "sqlite";

    // Words of a FROM clause that are no alias, and that a condition does not hold outside parentheses
    private static final Set<String> JOIN_WORDS = Set.of(
        "APPLY", "CROSS", "FULL", "INNER", "JOIN", "NATURAL", "ON", "OUTER", "STRAIGHT_JOIN", "USING");

    // Words of a select list that name no column
    private static final Set<String> EXPRESSION_WORDS = Set.of(
        "AND", "BETWEEN", "CASE", "DISTINCT", "ELSE", "END", "IN", "IS", "LIKE", "NOT", "NULL", "OR", "THEN", "WHEN");

    private static final Set<String> AGGREGATES = Set.of("AVG", "COUNT", "MAX", "MIN", "SUM");

    private static final Set<String> SET_OPERATIONS = Set.of("EXCEPT", "INTERSECT", "MINUS", "UNION");

    // The table whose rows are read, when the statement has the same one in its FROM
    private static final String ROWS_ALIAS = "chr_rows";

    /**
     * A table or query of the FROM clause.
     *
     * @param name      the table as written, null for a query
     * @param parts     the parts of its name, empty for a query
     * @param alias     null without one
     * @param qualifier what the statement can write before a column of it: the alias or the last part of the name, as written
     */
    private record Source(@Nullable String name, @NotNull List<Name> parts, @Nullable Name alias, @NotNull String qualifier) {
        @NotNull
        String exposedName() {
            return alias != null ? alias.text() : parts.getLast().text();
        }
    }

    private final String from;
    @Nullable
    private final String condition;
    private final List<Source> sources;
    // Folded, see fold()
    private final Set<String> withNames;
    // The columns of USING, upper case
    private final Set<String> mergedColumns;
    // What stands before the columns of SET, null elements for those without it
    private final List<Name> setQualifiers;

    private SQLAffectedRowsJoin(
        @NotNull String from,
        @Nullable String condition,
        @NotNull List<Source> sources,
        @NotNull Set<String> withNames,
        @NotNull Set<String> mergedColumns,
        @NotNull List<Name> setQualifiers
    ) {
        this.from = from;
        this.condition = condition;
        this.sources = sources;
        this.withNames = withNames;
        this.mergedColumns = mergedColumns;
        this.setQualifiers = setQualifiers;
    }

    /**
     * Reads a statement that is not a plain one.
     *
     * @param tokens those of the whole text
     * @return null when its rows can't be told with certainty
     */
    @Nullable
    static SQLAffectedRowsQuery read(
        @NotNull String text,
        @NotNull List<CodeToken> tokens,
        @NotNull SQLDialect dialect,
        boolean transactSql,
        boolean mysql
    ) {
        return switch (dialect.getDialectId()) {
            case SQLSERVER, POSTGRESQL, ORACLE, MYSQL, SQLITE -> new JoinReader(text, tokens, dialect, transactSql, mysql).readStatement();
            default -> null;
        };
    }

    /**
     * Finds the table that the statement changes as the server does, and its rows.
     */
    @NotNull
    SQLAffectedRowsQuery bind(@NotNull SQLAffectedRowsQuery query, @NotNull SQLDialect dialect, @NotNull SQLUndoTable.Reader reader)
        throws DBException {
        Target target = query.getTarget();
        Source source = switch (dialect.getDialectId()) {
            case SQLSERVER -> findSourceSQLServer(target, reader);
            case MYSQL -> findSourceMySQL(target, reader);
            default -> null;
        };
        if (source == null) {
            return query.bound(target, getExistsCondition(condition), SQLUndoTable.read(dialect, reader, target));
        }
        if (source.name() == null || isWithName(source.parts())
            || sources.stream().filter(other -> isSameName(other.exposedName(), source.exposedName())).count() != 1) {
            throw SQLUndoTable.refuseTable();
        }
        SQLUndoTable table = SQLUndoTable.read(dialect, reader,
            new Target(source.name(), source.name(), source.parts(), target.update(), target.setColumns()));
        StringBuilder rows = new StringBuilder(condition == null ? "" : "(" + condition + "\n) AND ");
        List<Column> key = getKey(table);
        for (int i = 0; i < key.size(); i++) {
            String column = "." + key.get(i).quotedName();
            rows.append(i == 0 ? "" : " AND ").append(source.qualifier()).append(column).append(" = ").append(ROWS_ALIAS).append(column);
        }
        return query.bound(
            new Target(table.fullName + " " + ROWS_ALIAS, source.name(), source.parts(), target.update(), target.setColumns()),
            getExistsCondition(rows.toString()), table);
    }

    // Each part of the user's text on its own line: it may end with a line comment
    @NotNull
    private String getExistsCondition(@Nullable String condition) {
        return "EXISTS (SELECT 1\nFROM " + from + (condition == null ? "" : "\nWHERE " + condition) + "\n)";
    }

    // A key that can change serves as well: the rows are read before the statement runs
    @NotNull
    private static List<Column> getKey(@NotNull SQLUndoTable table) throws DBException {
        String refusal = ModelSQLMessages.model_sql_undo_refused_no_key;
        for (Key key : table.keys) {
            if (key.identifying()) {
                List<Column> columns = key.columns().stream().map(table::findColumn).toList();
                if (columns.stream().allMatch(column -> column != null && table.isEqualOnlyToItself(column))) {
                    return columns;
                }
                refusal = ModelSQLMessages.model_sql_undo_refused_key_type;
            }
        }
        throw new SQLUndoRefusedException(refusal);
    }

    /**
     * SQL Server: an alias of that name, else the one place of FROM that is the same table, however it is written, and of
     * several the one without an alias. The names are compared by the server, whose collation may tell cases apart.
     * A synonym or a view of the table is another object here as it is for the server: the table is then not in FROM.
     *
     * @return null when the table is not in FROM: every row that fits the condition is changed
     */
    @Nullable
    private Source findSourceSQLServer(@NotNull Target target, @NotNull SQLUndoTable.Reader reader) throws DBException {
        SQLUndoTable.checkNames(target.parts(), 3);
        String name = target.parts().getLast().text();
        List<String> expressions = new ArrayList<>();
        String targetName = "N" + SQLUndoText.quote(target.name());
        expressions.add("CASE WHEN OBJECT_ID(" + targetName + ") IS NULL THEN 0 ELSE 1 END");
        for (Source source : sources) {
            if (source.name() != null) {
                SQLUndoTable.checkNames(source.parts(), 3);
            }
            if (source.alias() != null) {
                SQLUndoTable.checkNames(List.of(source.alias()), 1);
            }
            expressions.add(source.name() == null || isWithName(source.parts()) ? "0"
                : SQLUndoTableSQLServer.getSameObject(targetName, "N" + SQLUndoText.quote(source.name())));
            expressions.add("CASE WHEN N" + SQLUndoText.quote(source.exposedName()) + " = N" + SQLUndoText.quote(name) + " THEN 1 ELSE 0 END");
        }
        String[] row = SQLUndoTable.readRow(reader, "SELECT " + String.join(", ", expressions));
        List<Source> named = new ArrayList<>();
        List<Source> same = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            if (SQLUndoTable.isTrue(row[1 + 2 * i])) {
                same.add(sources.get(i));
            }
            if (SQLUndoTable.isTrue(row[2 + 2 * i])) {
                named.add(sources.get(i));
            }
        }
        if (target.parts().size() == 1 && named.size() == 1 && named.getFirst().alias() != null) {
            return named.getFirst();
        }
        List<Source> chosen = same.size() == 1 ? same : same.stream().filter(source -> source.alias() == null).toList();
        if (chosen.size() == 1 && (named.isEmpty() || named.equals(chosen))) {
            return chosen.getFirst();
        }
        if (!SQLUndoTable.isTrue(row[0]) || !same.isEmpty() || !named.isEmpty() || isWithName(target.parts())) {
            throw SQLUndoTable.refuseTable();
        }
        return null;
    }

    /**
     * MySQL and MariaDB: what the columns of SET are qualified with, or what DELETE names.
     */
    @NotNull
    private Source findSourceMySQL(@NotNull Target target, @NotNull SQLUndoTable.Reader reader) throws DBException {
        // Names of tables and aliases differ by case where this is 0
        boolean ignoreCase = !"0".equals(SQLUndoTable.readRow(reader, "SELECT CAST(@@lower_case_table_names AS CHAR)")[0]);
        if (!target.update()) {
            List<Source> found = sources.stream().filter(source -> source.alias() != null
                ? isSameName(List.of(source.alias()), target.parts(), ignoreCase)
                : isSameName(source.parts(), target.parts(), ignoreCase)).toList();
            if (found.size() != 1) {
                throw SQLUndoTable.refuseTable();
            }
            return found.getFirst();
        }
        if (target.setColumns() == null) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_set);
        }
        Set<Source> found = new HashSet<>();
        List<Set<String>> columns = null;
        for (int i = 0; i < setQualifiers.size(); i++) {
            Name qualifier = setQualifiers.get(i);
            List<Source> owners = new ArrayList<>();
            if (qualifier != null) {
                for (Source source : sources) {
                    if (isSameName(source.exposedName(), qualifier.text(), ignoreCase)) {
                        owners.add(source);
                    }
                }
            } else {
                // A query of FROM that has the column too makes it ambiguous, and the server refuses the statement
                String column = target.setColumns().get(i).text().toUpperCase(Locale.ENGLISH);
                if (columns == null) {
                    columns = readColumns(reader);
                }
                for (int j = 0; j < sources.size(); j++) {
                    if (columns.get(j).contains(column) && !mergedColumns.contains(column)) {
                        owners.add(sources.get(j));
                    }
                }
            }
            if (owners.size() != 1) {
                throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_set);
            }
            found.add(owners.getFirst());
        }
        if (found.size() != 1) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_set);
        }
        return found.iterator().next();
    }

    // SHOW resolves a name as the statement does, also that of a temporary table in front of another one
    @NotNull
    private List<Set<String>> readColumns(@NotNull SQLUndoTable.Reader reader) throws DBException {
        List<Set<String>> result = new ArrayList<>();
        for (Source source : sources) {
            Set<String> columns = new HashSet<>();
            if (source.name() != null && !isWithName(source.parts())) {
                SQLUndoTable.checkNames(source.parts(), 2);
                for (String[] row : reader.read("SHOW COLUMNS FROM " + source.name())) {
                    columns.add(row[0].toUpperCase(Locale.ENGLISH));
                }
            }
            result.add(columns);
        }
        return result;
    }

    private boolean isWithName(@NotNull List<Name> parts) {
        return parts.size() == 1 && withNames.contains(fold(parts.getFirst().text()));
    }

    private static boolean isSameName(@NotNull List<Name> parts, @NotNull List<Name> others, boolean ignoreCase) {
        if (parts.size() != others.size()) {
            return false;
        }
        for (int i = 0; i < parts.size(); i++) {
            if (!isSameName(parts.get(i).text(), others.get(i).text(), ignoreCase)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSameName(@NotNull String name, @NotNull String other, boolean ignoreCase) {
        return ignoreCase ? name.equalsIgnoreCase(other) : name.equals(other);
    }

    // Whether some server may take the names for one
    private static boolean isSameName(@NotNull String name, @NotNull String other) {
        return fold(name).equals(fold(other));
    }

    // Without case, accents, width and trailing spaces, which collations may ignore
    @NotNull
    private static String fold(@NotNull String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("\\p{M}", "").stripTrailing()
            .toUpperCase(Locale.ENGLISH).toLowerCase(Locale.ENGLISH);
    }

    /**
     * Reads the forms that each database has.
     */
    private static final class JoinReader extends SQLAffectedRowsQuery.Reader {
        private final String dialectId;
        private final List<Source> sources = new ArrayList<>();
        private final List<Join> joins = new ArrayList<>();
        private final Set<String> withNames = new HashSet<>();
        private final Set<String> mergedColumns = new HashSet<>();
        // Conditions and queries, each a first token and the one after the last
        private final List<int[]> readings = new ArrayList<>();

        JoinReader(@NotNull String text, @NotNull List<CodeToken> tokens, @NotNull SQLDialect dialect, boolean transactSql, boolean mysql) {
            super(text, tokens, text, dialect, transactSql, mysql);
            dialectId = dialect.getDialectId();
        }

        @Nullable
        SQLAffectedRowsQuery readStatement() {
            // Usual before a T-SQL WITH, which must be the first of its statement
            while (transactSql && isCharacterAt(pos, ";")) {
                pos++;
            }
            int start = pos;
            String with = null;
            if (isWordAt(pos, "WITH")) {
                if (dialectId.equals(ORACLE) || !readWith()) {
                    return null;
                }
                with = getText(start, pos);
            } else if (start > 0) {
                return null;
            }
            SQLAffectedRowsQuery query = null;
            if (with != null) {
                query = readPlainStatement(with);
            }
            if (query == null) {
                query = readJoin(with);
            }
            return query == null || with == null ? query : query.with(with);
        }

        /**
         * The form without a join after a WITH, by the reader of that form.
         */
        @Nullable
        private SQLAffectedRowsQuery readPlainStatement(@NotNull String with) {
            SQLAffectedRowsQuery query = new SQLAffectedRowsQuery.Reader(text, tokens.subList(pos, tokens.size()),
                getText(pos, tokens.size()), dialect, transactSql, mysql).read();
            if (query == null || isWithName(query.getTarget().parts()) || !isReading()
                || !isDetermined(pos, tokens.size()) || !isSameSelect(with, null, null)) {
                return null;
            }
            return query;
        }

        @Nullable
        private SQLAffectedRowsQuery readJoin(@Nullable String with) {
            boolean update = isWordAt(pos, "UPDATE");
            if (!update && !isWordAt(pos, "DELETE")) {
                return null;
            }
            pos++;
            int fromStart;
            int fromEnd;
            int setStart = -1;
            int setEnd = -1;
            String name = "";
            String reference = "";
            String alias = null;
            if (mysql && update) {
                fromStart = pos;
                if (!readFrom() || !isWordAt(pos, "SET")) {
                    return null;
                }
                fromEnd = pos;
                setStart = pos;
                if (!skipAssignments(false)) {
                    return null;
                }
                setEnd = pos;
            } else {
                boolean from = !update && isWordAt(pos, "FROM");
                if (from) {
                    pos++;
                }
                int nameStart = pos;
                if (!readTableName()) {
                    return null;
                }
                name = getText(nameStart, pos);
                if (!transactSql && !mysql) {
                    boolean as = isWordAt(pos, "AS");
                    if (as) {
                        pos++;
                    }
                    if (isAlias(pos)) {
                        alias = tokens.get(pos).text();
                        tableNames.add(upper(pos));
                        pos++;
                    } else if (as) {
                        return null;
                    }
                }
                reference = getText(nameStart, pos);
                if (update) {
                    setStart = pos;
                    if (!isWordAt(pos, "SET") || !skipAssignments(true)) {
                        return null;
                    }
                    setEnd = pos;
                }
                if (!isWordAt(pos, "FROM") && !isWordAt(pos, "USING") || !isSourceWord(update, from, isWordAt(pos, "USING"))) {
                    return null;
                }
                fromStart = ++pos;
                if (!readFrom()) {
                    return null;
                }
                fromEnd = pos;
            }
            String condition = null;
            if (pos < tokens.size()) {
                if (!isWordAt(pos, "WHERE") || pos + 1 >= tokens.size()) {
                    return null;
                }
                condition = getText(pos + 1, tokens.size());
                readings.add(new int[] {pos + 1, tokens.size()});
            }
            String from = getText(fromStart, fromEnd);
            if (!isReading() || !isDetermined(fromStart, tokens.size()) || !isSameSelect(with, from, condition)) {
                return null;
            }
            if (update) {
                // Again with the names of FROM, which may stand after SET
                pos = setStart;
                skipAssignments(!mysql);
                if (!isSameAssignments(getText(setStart, setEnd))) {
                    return null;
                }
            }
            if (!mysql && !transactSql) {
                String exposed = alias != null ? alias : nameParts.getLast().text();
                if (isWithName(nameParts) || sources.stream().anyMatch(source -> isSameName(source.exposedName(), exposed))) {
                    return null;
                }
            }
            return create(new Target(reference, name, nameParts, update, setColumns), null,
                new SQLAffectedRowsJoin(from, condition, sources, withNames, mergedColumns, new ArrayList<>(setQualifiers)));
        }

        // Which word the database has before the other tables
        private boolean isSourceWord(boolean update, boolean from, boolean using) {
            return switch (dialectId) {
                case SQLSERVER -> !using;
                case POSTGRESQL -> update ? !using : from && using;
                case ORACLE -> !update || !using;
                case SQLITE -> update && !using;
                // DELETE t FROM …, DELETE FROM t USING …
                case MYSQL -> from == using;
                default -> false;
            };
        }

        /**
         * Reads {@code WITH name [(columns)] AS (SELECT …), …} up to the statement.
         */
        private boolean readWith() {
            do {
                pos++;
                if (!isAlias(pos)) {
                    return false;
                }
                String name = tokens.get(pos).text();
                tableNames.add(upper(pos));
                pos++;
                if (isCharacterAt(pos, "(") && !skipNames()) {
                    return false;
                }
                if (!isWordAt(pos, "AS")) {
                    return false;
                }
                pos++;
                if (dialectId.equals(POSTGRESQL) || dialectId.equals(SQLITE)) {
                    if (isWordAt(pos, "NOT")) {
                        pos++;
                        if (!isWordAt(pos, "MATERIALIZED")) {
                            return false;
                        }
                    }
                    if (isWordAt(pos, "MATERIALIZED")) {
                        pos++;
                    }
                }
                int body = pos;
                if (!readQuery() || !withNames.add(fold(name))) {
                    return false;
                }
                for (int i = body; i < pos; i++) {
                    // It would read itself
                    if (tokens.get(i).name() && isSameName(tokens.get(i).text(), name)) {
                        return false;
                    }
                }
            } while (isCharacterAt(pos, ","));
            return true;
        }

        /**
         * Reads the tables and queries of a FROM clause with their joins.
         */
        private boolean readFrom() {
            if (!readSource()) {
                return false;
            }
            while (pos < tokens.size()) {
                Join join = new Join();
                if (isCharacterAt(pos, ",")) {
                    pos++;
                    joins.add(join.withSimple(true));
                    if (!readSource()) {
                        return false;
                    }
                    continue;
                }
                if (!isJoinAt(pos)) {
                    return true;
                }
                if (isWordAt(pos, "INNER")) {
                    pos++;
                } else if (isWordAt(pos, "CROSS")) {
                    join.setCross(true);
                    pos++;
                } else if (!isWordAt(pos, "JOIN")) {
                    join.setLeft(isWordAt(pos, "LEFT"));
                    join.setRight(isWordAt(pos, "RIGHT"));
                    join.setFull(isWordAt(pos, "FULL"));
                    pos++;
                    if (isWordAt(pos, "OUTER")) {
                        pos++;
                    }
                }
                if (!isWordAt(pos, "JOIN")) {
                    return false;
                }
                pos++;
                joins.add(join);
                if (!readSource()) {
                    return false;
                }
                if (join.isCross()) {
                    continue;
                }
                if (isWordAt(pos, "ON")) {
                    int start = ++pos;
                    skipCondition();
                    if (pos == start) {
                        return false;
                    }
                    readings.add(new int[] {start, pos});
                } else if (isWordAt(pos, "USING") && isCharacterAt(pos + 1, "(")) {
                    int start = ++pos;
                    if (!skipNames()) {
                        return false;
                    }
                    for (int i = start; i < pos; i++) {
                        if (tokens.get(i).name()) {
                            mergedColumns.add(upper(i));
                        }
                    }
                } else {
                    return false;
                }
            }
            return true;
        }

        /**
         * Reads {@code name [[AS] alias]} or {@code (SELECT …) [AS] alias [(columns)]}.
         */
        private boolean readSource() {
            String name = null;
            List<Name> parts = new ArrayList<>();
            int start = pos;
            if (isCharacterAt(pos, "(")) {
                if (!readQuery()) {
                    return false;
                }
            } else {
                while (parts.isEmpty() ? isAlias(pos) : pos < tokens.size() && tokens.get(pos).name() && isPlainCode(pos)) {
                    tableNames.add(upper(pos));
                    parts.add(getName(pos++));
                    if (!isCharacterAt(pos, ".")) {
                        name = getText(start, pos);
                        break;
                    }
                    while (isCharacterAt(pos, ".")) {
                        pos++;
                    }
                }
                if (name == null || parts.size() > 3) {
                    return false;
                }
            }
            boolean as = isWordAt(pos, "AS");
            if (as) {
                pos++;
            }
            Name alias = null;
            String qualifier;
            if (isAlias(pos) && !isJoinAt(pos)) {
                alias = getName(pos);
                tableNames.add(upper(pos));
                qualifier = getText(pos, pos + 1);
                pos++;
                if (name == null && isCharacterAt(pos, "(") && !skipNames()) {
                    return false;
                }
            } else if (as || name == null) {
                return false;
            } else {
                qualifier = getText(pos - 1, pos);
            }
            sources.add(new Source(name, parts, alias, qualifier));
            return true;
        }

        // A query in parentheses
        private boolean readQuery() {
            int start = pos;
            if (!isCharacterAt(pos, "(") || !isWordAt(pos + 1, "SELECT") && !isWordAt(pos + 1, "VALUES")) {
                return false;
            }
            int depth = 0;
            do {
                if (pos >= tokens.size()) {
                    return false;
                }
                depth += getDepthChange(tokens.get(pos++));
            } while (depth > 0);
            readings.add(new int[] {start, pos});
            return true;
        }

        // Names in parentheses
        private boolean skipNames() {
            do {
                pos++;
                if (pos >= tokens.size() || !tokens.get(pos).name() || !isPlainCode(pos)) {
                    return false;
                }
                pos++;
            } while (isCharacterAt(pos, ","));
            return isCharacterAt(pos++, ")");
        }

        // To the next table, SET, WHERE or the end
        private void skipCondition() {
            int depth = 0;
            for (; pos < tokens.size(); pos++) {
                if (depth == 0 && (isCharacterAt(pos, ",") || isJoinAt(pos) || isWordAt(pos, "SET") || isWordAt(pos, "WHERE"))) {
                    return;
                }
                depth += getDepthChange(tokens.get(pos));
            }
        }

        private boolean isJoinAt(int index) {
            // LEFT and RIGHT are functions too
            return isWordAt(index, "JOIN") || isWordAt(index, "INNER") || isWordAt(index, "CROSS") || isWordAt(index, "FULL")
                || (isWordAt(index, "LEFT") || isWordAt(index, "RIGHT")) && (isWordAt(index + 1, "JOIN") || isWordAt(index + 1, "OUTER"));
        }

        private boolean isAlias(int index) {
            return isName(index) && (tokens.get(index).quoted() || !JOIN_WORDS.contains(upper(index)));
        }

        @NotNull
        private String upper(int index) {
            return SQLAffectedRowsQuery.upper(tokens.get(index));
        }

        private boolean isWithName(@NotNull List<Name> parts) {
            return parts.size() == 1 && withNames.contains(fold(parts.getFirst().text()));
        }

        /**
         * Whether every condition and query found only reads.
         */
        private boolean isReading() {
            Set<String> names = new HashSet<>();
            for (int[] reading : readings) {
                names.addAll(getUnqualifiedNames(reading[0], reading[1]));
            }
            for (int[] reading : readings) {
                if (!isReadingCondition(reading[0], reading[1], names) || !isDetermined(reading[0], reading[1])) {
                    return false;
                }
                int depth = 0;
                for (int i = reading[0]; i < reading[1]; i++) {
                    depth += getDepthChange(tokens.get(i));
                    if (depth == 0 && isKeyword(i) && JOIN_WORDS.contains(upper(i))) {
                        return false;
                    }
                }
            }
            return true;
        }

        /**
         * Whether the queries among the tokens give the same rows at every reading as far as their clauses tell: the server
         * is free to choose the row of a group that DISTINCT ON keeps, and that a column outside GROUP BY is taken from
         * (MariaDB, MySQL and SQLite; the others refuse such a column).
         */
        private boolean isDetermined(int from, int to) {
            for (int i = from; i < to; i++) {
                if (isWordAt(i, "DISTINCT") && isWordAt(i + 1, "ON")
                    || (mysql || dialectId.equals(SQLITE)) && isWordAt(i, "SELECT") && !isGroupingDetermined(i + 1)) {
                    return false;
                }
            }
            return true;
        }

        private boolean isGroupingDetermined(int from) {
            int depth = 0;
            int listEnd = -1;
            int group = -1;
            int having = -1;
            int end = from;
            boolean grouped = false;
            for (; end < tokens.size(); end++) {
                int change = getDepthChange(tokens.get(end));
                if (depth + change < 0 || depth == 0 && isKeyword(end) && SET_OPERATIONS.contains(upper(end))) {
                    break;
                }
                depth += change;
                if (isCharacterAt(end, "(") && isWordAt(end + 1, "SELECT")) {
                    // Its own groups are looked at by themselves
                    int inner = 0;
                    do {
                        inner += getDepthChange(tokens.get(end++));
                    } while (inner > 0 && end < tokens.size());
                    end--;
                    depth--;
                    continue;
                }
                if (depth == 0 && listEnd < 0 && isWordAt(end, "FROM")) {
                    listEnd = end;
                } else if (depth == 0 && isWordAt(end, "GROUP")) {
                    group = end;
                } else if (depth == 0 && isWordAt(end, "HAVING")) {
                    having = end;
                }
                grouped |= isAggregate(end);
            }
            if (!grouped && group < 0 && having < 0) {
                return true;
            }
            Set<String> groupColumns = new HashSet<>();
            if (group >= 0) {
                if (!isWordAt(group + 1, "BY")) {
                    return false;
                }
                int i = group + 1;
                do {
                    i++;
                    int start = i;
                    while (i < tokens.size() && tokens.get(i).name() && isCharacterAt(i + 1, ".")) {
                        i += 2;
                    }
                    if (i >= tokens.size() || !tokens.get(i).name()) {
                        return false;
                    }
                    groupColumns.add(getColumnText(start, ++i));
                } while (isCharacterAt(i, ","));
                if (i != (having < 0 ? end : having)) {
                    return false;
                }
            }
            return isGroupedList(from, listEnd < 0 ? end : listEnd, groupColumns)
                && (having < 0 || isGroupedList(having + 1, end, groupColumns));
        }

        private boolean isAggregate(int index) {
            return isCharacterAt(index + 1, "(") && isKeyword(index) && AGGREGATES.contains(upper(index));
        }

        // Whether the expressions use nothing of a group but its columns and aggregates
        private boolean isGroupedList(int from, int to, @NotNull Set<String> groupColumns) {
            int i = from;
            while (i < to) {
                if (isWordAt(i, "SELECT")) {
                    return false;
                }
                if (isAggregate(i)) {
                    int depth = 0;
                    i++;
                    do {
                        depth += getDepthChange(tokens.get(i++));
                    } while (depth > 0 && i < to);
                    continue;
                }
                if (isCharacterAt(i, "*") && (i == from || isCharacterAt(i - 1, ",") || isCharacterAt(i - 1, "."))) {
                    return false;
                }
                if (!tokens.get(i).name() || isKeyword(i) && (isCharacterAt(i + 1, "(") || EXPRESSION_WORDS.contains(upper(i)))) {
                    i++;
                    continue;
                }
                if (isWordAt(i, "AS")) {
                    // An alias or the type of a cast
                    i += 2;
                    continue;
                }
                if (i > from && (i + 1 == to || isCharacterAt(i + 1, ",")) && isExpressionEnd(i - 1)) {
                    // An alias without AS
                    i++;
                    continue;
                }
                int start = i;
                while (isCharacterAt(i + 1, ".") && i + 2 < to) {
                    i += 2;
                }
                if (!groupColumns.contains(getColumnText(start, ++i))) {
                    return false;
                }
            }
            return true;
        }

        private boolean isExpressionEnd(int index) {
            CodeToken token = tokens.get(index);
            return token.name() ? !isKeyword(index) || !EXPRESSION_WORDS.contains(upper(index)) || isWordAt(index, "END")
                : isCharacterAt(index, ")") || token.text().equals(SQLReadOnlyCheck.STRING_TOKEN_TEXT)
                    || Character.isDigit(token.text().charAt(0));
        }

        @NotNull
        private String getColumnText(int from, int to) {
            StringBuilder result = new StringBuilder();
            for (int i = from; i < to; i++) {
                result.append(upper(i));
            }
            return result.toString();
        }

        /**
         * Whether JSQLParser reads the same WITH, FROM and WHERE, with nothing else.
         *
         * @param from null when there is only a WITH to read
         */
        private boolean isSameSelect(@Nullable String with, @Nullable String from, @Nullable String condition) {
            String select = (with == null ? "" : with + "\n") + "SELECT 1" + (from == null ? "" : "\nFROM " + from)
                + (condition == null ? "" : "\nWHERE " + condition);
            PlainSelect parsed;
            try {
                if (!(SQLSemanticProcessor.parseQuery(dialect, select) instanceof PlainSelect plainSelect)) {
                    return false;
                }
                parsed = plainSelect;
            } catch (Throwable e) {
                log.debug("Affected rows are not counted, the tables of the statement can't be parsed: " + e.getMessage());
                return false;
            }
            if (CommonUtils.safeList(parsed.getWithItemsList()).size() != withNames.size()
                || parsed.getGroupBy() != null || parsed.getHaving() != null || parsed.getQualify() != null
                || !CommonUtils.isEmpty(parsed.getOrderByElements()) || parsed.getLimit() != null || parsed.getOffset() != null
                || parsed.getFetch() != null || parsed.getForMode() != null || parsed.getOracleHierarchical() != null
                || !CommonUtils.isEmpty(parsed.getLateralViews()) || (parsed.getWhere() != null) != (condition != null)) {
                return false;
            }
            if (from == null) {
                return parsed.getFromItem() == null;
            }
            List<Join> parsedJoins = CommonUtils.safeList(parsed.getJoins());
            if (parsedJoins.size() != joins.size() || !isSameSource(sources.getFirst(), parsed.getFromItem())) {
                return false;
            }
            for (int i = 0; i < joins.size(); i++) {
                Join join = joins.get(i);
                Join parsedJoin = parsedJoins.get(i);
                if (parsedJoin.isSimple() != join.isSimple() || parsedJoin.isCross() != join.isCross()
                    || parsedJoin.isLeft() != join.isLeft() || parsedJoin.isRight() != join.isRight() || parsedJoin.isFull() != join.isFull()
                    || parsedJoin.isNatural() || parsedJoin.isStraight() || parsedJoin.isApply() || parsedJoin.isSemi()
                    || parsedJoin.isGlobal() || parsedJoin.isWindowJoin() || parsedJoin.getJoinHint() != null
                    || parsedJoin.getOnExpressions().size() + (parsedJoin.getUsingColumns().isEmpty() ? 0 : 1)
                    != (join.isSimple() || join.isCross() ? 0 : 1)
                    || !isSameSource(sources.get(i + 1), parsedJoin.getFromItem())) {
                    return false;
                }
            }
            return true;
        }

        private static boolean isSameSource(@NotNull Source source, @Nullable FromItem item) {
            if (item == null || item.getPivot() != null || item.getUnPivot() != null || item.getSampleClause() != null) {
                return false;
            }
            String alias = item.getAlias() == null ? null : item.getAlias().getName();
            if (source.alias() == null ? alias != null : alias == null || !alias.contains(source.alias().text())) {
                return false;
            }
            if (source.name() == null) {
                return item instanceof ParenthesedSelect || item instanceof ParenthesedFromItem;
            }
            return item instanceof Table table && table.getIndexHint() == null && table.getSqlServerHints() == null
                && table.getNameParts().stream().filter(part -> !CommonUtils.isEmpty(part)).count() == source.parts().size();
        }

        /**
         * Whether JSQLParser can read the assignments. Those it reads otherwise are not known: {@link #setColumns} is null then.
         */
        private boolean isSameAssignments(@NotNull String assignments) {
            try {
                if (!(SQLSemanticProcessor.parseQuery(dialect, "UPDATE t " + assignments) instanceof Update update)
                    || update.getFromItem() != null || update.getWhere() != null) {
                    return false;
                }
                if (!isSameSetColumns(update)) {
                    setColumns = null;
                }
                return true;
            } catch (Throwable e) {
                log.debug("Affected rows are not counted, the assignments of the statement can't be parsed: " + e.getMessage());
                return false;
            }
        }
    }
}
