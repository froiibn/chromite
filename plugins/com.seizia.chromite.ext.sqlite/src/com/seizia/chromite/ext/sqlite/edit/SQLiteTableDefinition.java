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
package com.seizia.chromite.ext.sqlite.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The stored text of an SQLite {@code CREATE TABLE} statement ({@code sqlite_master.sql}), with the edits a table rebuild
 * needs (remove one foreign key clause, add one table constraint) and the ones a copy of the table in another database needs
 * (another name, without the foreign keys and collations that database can't have). Everything else of the text stays as
 * SQLite stored it.
 * <p>
 * 설계: SQLite는 저장된 테이블의 외래 키를 ALTER TABLE로 바꿀 수 없어 테이블을 다시 만들어야 한다. Generic 메타 모델은 CHECK, COLLATE,
 * 생성 열, ON CONFLICT, DEFERRABLE, WITHOUT ROWID 등을 읽지 않으므로 모델에서 CREATE TABLE을 만들면 이것들이 빠진다.
 * 그래서 SQLite가 저장한 원래 문장을 기준으로 하고, 바꿀 외래 키 절만 글에서 빼거나 넣는다(SQLite 문서의 12단계 ALTER TABLE 절차가
 * "원래 문장을 고쳐 새 테이블을 만든다"고 하는 것과 같다). 글은 SQLite 토큰 규칙(문자열, 따옴표·대괄호·역따옴표 식별자, 주석)으로
 * 나누어 괄호 깊이를 센다. 외래 키 절의 끝은 SQLite 문법(REFERENCES 이름 [(열)] {ON DELETE|UPDATE 동작 | MATCH 이름}
 * [[NOT] DEFERRABLE [INITIALLY DEFERRED|IMMEDIATE]])대로 읽는다. 찾는 절이 없거나 둘 이상이면 고치지 않고 null을 돌려준다
 * (호출하는 쪽이 명령을 거절한다): 짐작으로 다른 절을 지우지 않기 위해서다.
 * <p>
 * 변경 이력:
 * - 2026-12-16 최초 작성: SQLite 테이블 다시 만들기가 저장된 정의를 잃지 않게(결함 430, docs/chromite/swing-table-designer.md
 *   "SQLite 테이블 다시 만들기")
 * - 2026-12-26 외래 키를 선언한 순서대로 읽음({@link #getForeignKeys}): SQLite의 pragma는 외래 키의 이름을 알려 주지 않는다. 메타 모델이
 *   쓰므로 공개 클래스로 바꿈 (작업 744, docs/chromite/sqlite-metadata.md)
 * - 2026-12-28 열의 COLLATE를 읽음({@link #getCollations}): 이것도 pragma에 없다 (작업 884, docs/chromite/schema-compare.md
 *   "PostgreSQL과 SQLite의 열 정렬 규칙")
 * - 2026-12-28 다른 DB에 같은 테이블이나 열을 만들 글을 줌({@link #withName}, {@link #withoutForeignKeys}, {@link #withoutCollation},
 *   {@link #getAddedColumn}) (작업 960, docs/chromite/schema-compare.md "SQLite의 저장된 정의")
 * - 2026-12-28 pragma가 알려 주지 않는 것을 읽음({@link #getOptions}, {@link #getChecks}, {@link #getDeclaredType},
 *   {@link #getGenerationExpression}): 스키마 비교가 있는 테이블의 차이를 보인다 (작업 960, 같은 문서 "SQLite에서 알리기만 하는 차이")
 * - 2026-12-28 CREATE INDEX의 열과 식, 조건을 읽음({@link #parseIndex}) (작업 1029, 같은 문서 "인덱스의 조건")
 */
public final class SQLiteTableDefinition {

    // What can follow the type in a column definition
    private static final List<String> COLUMN_CLAUSES = List.of("CONSTRAINT", "PRIMARY", "NOT", "NULL", "UNIQUE", "CHECK", "DEFAULT",
        "COLLATE", "REFERENCES", "GENERATED", "AS");

    private enum Kind { SPACE, COMMENT, WORD, QUOTED, STRING, PUNCT }

    private record Token(@NotNull Kind kind, int start, int end) {
    }

    /**
     * One comma-separated part of the column list: a column definition or a table constraint (indexes into {@link #tokens}).
     */
    private record Item(int first, int last) {
    }

    /**
     * A foreign key as declared.
     *
     * @param name the constraint name, null if it has none
     */
    public record ForeignKey(@Nullable String name, @NotNull List<String> columns, @NotNull String refTable) {
    }

    /**
     * What a CREATE INDEX statement indexes.
     *
     * @param parts       a column's name or the text of an expression, with the collation and DESC that are written
     * @param expressions for each part whether it is an expression: a column can be named {@code a - b}
     * @param condition   the condition of a partial index
     */
    public record Index(@NotNull List<String> parts, @NotNull List<Boolean> expressions, @Nullable String condition) {
    }

    private final String text;
    // Significant tokens only (no white space, no comments)
    private final List<Token> tokens = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private int closeIndex = -1;

    private SQLiteTableDefinition(@NotNull String text) {
        this.text = text;
    }

    /**
     * @return null if the text is not a {@code CREATE TABLE … (…)} statement
     */
    @Nullable
    public static SQLiteTableDefinition parse(@NotNull String text) {
        SQLiteTableDefinition definition = new SQLiteTableDefinition(text);
        definition.addTokens();
        return definition.splitItems() ? definition : null;
    }

    /**
     * @return null if the text is not a {@code CREATE INDEX … (…)} statement
     */
    @Nullable
    public static Index parseIndex(@NotNull String text) {
        SQLiteTableDefinition definition = new SQLiteTableDefinition(text);
        definition.addTokens();
        int open = 0;
        while (open < definition.tokens.size() && !definition.isPunct(open, '(')) {
            open++;
        }
        int close = definition.matchingClose(open);
        if (close < 0) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        List<Boolean> expressions = new ArrayList<>();
        int first = open + 1;
        for (int i = first; i <= close; i++) {
            if (i == close || definition.isPunct(i, ',')) {
                definition.addIndexPart(first, i - 1, parts, expressions);
                first = i + 1;
            } else if (definition.isPunct(i, '(')) {
                i = definition.matchingClose(i);
            }
        }
        String condition = definition.isWord(close + 1, "WHERE") ? definition.getLine(close + 2, definition.tokens.size() - 1) : null;
        return new Index(parts, expressions, condition);
    }

    private void addIndexPart(int first, int last, @NotNull List<String> parts, @NotNull List<Boolean> expressions) {
        int end = last;
        String suffix = "";
        if (isWord(end, "DESC")) {
            suffix = " DESC";
            end--;
        } else if (isWord(end, "ASC")) {
            end--;
        }
        if (end - 2 >= first && isWord(end - 1, "COLLATE")) {
            suffix = " COLLATE " + identifier(end).toUpperCase(Locale.ENGLISH) + suffix;
            end -= 2;
        }
        parts.add((first == end ? identifier(first) : getLine(first, end)) + suffix);
        expressions.add(first != end);
    }

    @NotNull
    String getText() {
        return text;
    }

    /**
     * Whether the text is a {@code CREATE VIRTUAL TABLE} statement.
     */
    public static boolean isVirtualTable(@NotNull String text) {
        SQLiteTableDefinition definition = new SQLiteTableDefinition(text);
        definition.addTokens();
        return definition.isWord(0, "CREATE") && definition.isWord(1, "VIRTUAL");
    }

    private void addTokens() {
        for (Token token : tokenize(text)) {
            if (token.kind() != Kind.SPACE && token.kind() != Kind.COMMENT) {
                tokens.add(token);
            }
        }
    }

    /**
     * The foreign keys in the order they are declared.
     */
    @NotNull
    public List<ForeignKey> getForeignKeys() {
        List<ForeignKey> keys = new ArrayList<>();
        for (Item item : items) {
            int start = item.first();
            String constraintName = null;
            if (isWord(start, "CONSTRAINT")) {
                constraintName = identifier(start + 1);
                start += 2;
            }
            if (isWord(start, "FOREIGN") && isWord(start + 1, "KEY") && isPunct(start + 2, '(')) {
                int close = matchingClose(start + 2);
                if (close > 0 && isWord(close + 1, "REFERENCES")) {
                    keys.add(new ForeignKey(constraintName, identifierList(start + 2, close), identifier(close + 2)));
                }
            } else if (!isTableConstraintStart(item.first())) {
                for (int k = item.first() + 1; k <= item.last(); k++) {
                    if (isPunct(k, '(')) {
                        k = matchingClose(k);
                    } else if (isWord(k, "REFERENCES")) {
                        String name = k - 2 > item.first() && isWord(k - 2, "CONSTRAINT") ? identifier(k - 1) : null;
                        keys.add(new ForeignKey(name, List.of(identifier(item.first())), identifier(k + 1)));
                    }
                }
            }
        }
        return keys;
    }

    /**
     * The collations of the columns that declare one, by the column's name in lower case. SQLite takes the last of several.
     */
    @NotNull
    public Map<String, String> getCollations() {
        Map<String, String> collations = new HashMap<>();
        for (Item item : items) {
            if (isTableConstraintStart(item.first())) {
                continue;
            }
            for (int k = item.first() + 1; k <= item.last(); k++) {
                if (isPunct(k, '(')) {
                    // An expression with its own collation
                    k = matchingClose(k);
                } else if (isWord(k, "COLLATE")) {
                    collations.put(identifier(item.first()).toLowerCase(Locale.ENGLISH), identifier(k + 1));
                }
            }
        }
        return collations;
    }

    /**
     * The options after the column list (STRICT, WITHOUT ROWID), in upper case and in the order of the alphabet.
     */
    @NotNull
    public List<String> getOptions() {
        List<String> options = new ArrayList<>();
        for (int i = closeIndex + 1; i < tokens.size(); i++) {
            if (isWord(i, "WITHOUT")) {
                i++;
                options.add("WITHOUT " + identifier(i).toUpperCase(Locale.ENGLISH));
            } else if (tokens.get(i).kind() == Kind.WORD) {
                options.add(tokenText(i).toUpperCase(Locale.ENGLISH));
            }
        }
        options.sort(null);
        return options;
    }

    /**
     * The conditions of the CHECK constraints in the definition of this column, or of the table's own ones.
     *
     * @param column null for the table's own constraints
     */
    @NotNull
    public List<String> getChecks(@Nullable String column) {
        List<String> checks = new ArrayList<>();
        for (Item item : items) {
            boolean tableConstraint = isTableConstraintStart(item.first());
            if (column == null ? !tableConstraint : tableConstraint || !column.equalsIgnoreCase(identifier(item.first()))) {
                continue;
            }
            for (int k = item.first(); k <= item.last(); k++) {
                if (isPunct(k, '(')) {
                    int close = matchingClose(k);
                    if (isWord(k - 1, "CHECK")) {
                        checks.add(getLine(k + 1, close - 1));
                    }
                    k = close;
                }
            }
        }
        return checks;
    }

    /**
     * The type of this column as it is declared, with its length: {@code VARCHAR(5)}.
     *
     * @return an empty text for a column without a type, null if there is no such column
     */
    @Nullable
    public String getDeclaredType(@NotNull String column) {
        Item item = findColumn(column);
        if (item == null) {
            return null;
        }
        StringBuilder type = new StringBuilder();
        for (int k = item.first() + 1; k <= item.last(); k++) {
            if (isPunct(k, '(')) {
                if (!type.isEmpty()) {
                    type.append(getLine(k, matchingClose(k)));
                }
                break;
            }
            if (tokens.get(k).kind() == Kind.WORD && COLUMN_CLAUSES.contains(tokenText(k).toUpperCase(Locale.ENGLISH))) {
                break;
            }
            type.append(type.isEmpty() ? "" : " ").append(identifier(k));
        }
        return type.toString();
    }

    /**
     * The expression that computes the values of this column.
     *
     * @return null for a column that is not a generated one
     */
    @Nullable
    public String getGenerationExpression(@NotNull String column) {
        Item item = findColumn(column);
        if (item != null) {
            for (int k = item.first() + 1; k <= item.last(); k++) {
                if (isPunct(k, '(')) {
                    int close = matchingClose(k);
                    if (isWord(k - 1, "AS")) {
                        return getLine(k + 1, close - 1);
                    }
                    k = close;
                }
            }
        }
        return null;
    }

    /**
     * The text of these tokens on one line, without the comments between them.
     */
    @NotNull
    private String getLine(int first, int last) {
        StringBuilder line = new StringBuilder();
        for (int i = first; i <= last; i++) {
            if (i > first && tokens.get(i).start() > tokens.get(i - 1).end()) {
                line.append(' ');
            }
            line.append(tokenText(i));
        }
        return line.toString();
    }

    /**
     * The text without the foreign key of these columns that references this table. A table constraint is removed with
     * its comma, a column constraint ({@code [CONSTRAINT name] REFERENCES …}) with the space before it.
     *
     * @param name the constraint name, used only to choose between several clauses of the same columns
     * @return null if no such clause is found, or more than one and the name does not single one out
     */
    @Nullable
    String removeForeignKey(@NotNull List<String> columns, @NotNull String refTable, @Nullable String name) {
        List<String> names = new ArrayList<>();
        List<int[]> candidates = findForeignKeys(columns, refTable, names);
        if (candidates.size() > 1 && name != null) {
            List<int[]> named = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                if (name.equalsIgnoreCase(names.get(i))) {
                    named.add(candidates.get(i));
                }
            }
            candidates = named;
        }
        return candidates.size() == 1 ? cut(text, candidates) : null;
    }

    /**
     * The text without all foreign keys of these columns that reference this table.
     */
    @NotNull
    String withoutForeignKeys(@NotNull List<String> columns, @NotNull String refTable) {
        return cut(text, findForeignKeys(columns, refTable, new ArrayList<>()));
    }

    /**
     * The text ranges of the foreign keys of these columns that reference this table, in the order of the text.
     *
     * @param names gets the constraint name of each, null for one without a name
     */
    @NotNull
    private List<int[]> findForeignKeys(@NotNull List<String> columns, @NotNull String refTable, @NotNull List<String> names) {
        List<int[]> candidates = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            int start = item.first();
            String constraintName = null;
            if (isWord(start, "CONSTRAINT")) {
                constraintName = identifier(start + 1);
                start += 2;
            }
            if (isWord(start, "FOREIGN") && isWord(start + 1, "KEY") && isPunct(start + 2, '(')) {
                // Table constraint: FOREIGN KEY (columns) REFERENCES table ...
                int close = matchingClose(start + 2);
                int references = close + 1;
                if (close < 0 || !isWord(references, "REFERENCES")) {
                    continue;
                }
                if (i > 0 && sameNames(identifierList(start + 2, close), columns) && refTable.equalsIgnoreCase(identifier(references + 1))) {
                    candidates.add(rangeOfItem(i));
                    names.add(constraintName);
                }
            } else if (!isTableConstraintStart(item.first())) {
                // Column definition: the column name, then its constraints, one of which may be REFERENCES ...
                if (columns.size() != 1 || !columns.get(0).equalsIgnoreCase(identifier(item.first()))) {
                    continue;
                }
                for (int k = item.first() + 1; k <= item.last(); k++) {
                    if (isPunct(k, '(')) {
                        k = matchingClose(k);
                    } else if (isWord(k, "REFERENCES") && refTable.equalsIgnoreCase(identifier(k + 1))) {
                        int clauseStart = k;
                        String clauseName = null;
                        if (k - 2 > item.first() && isWord(k - 2, "CONSTRAINT")) {
                            clauseStart = k - 2;
                            clauseName = identifier(k - 1);
                        }
                        int clauseEnd = foreignKeyClauseEnd(k, item.last());
                        candidates.add(new int[]{tokens.get(clauseStart - 1).end(), tokens.get(clauseEnd).end()});
                        names.add(clauseName);
                    }
                }
            }
        }
        return candidates;
    }

    /**
     * The text without these ranges, which are in its order.
     */
    @NotNull
    private static String cut(@NotNull String text, @NotNull List<int[]> ranges) {
        StringBuilder result = new StringBuilder(text);
        for (int i = ranges.size() - 1; i >= 0; i--) {
            result.delete(ranges.get(i)[0], ranges.get(i)[1]);
        }
        return result.toString();
    }

    /**
     * The table's name, without a schema.
     */
    @NotNull
    String getName() {
        int first = nameStart();
        return identifier(isPunct(first + 1, '.') ? first + 2 : first);
    }

    private int nameStart() {
        int index = 1;
        while (index < closeIndex && !isWord(index, "TABLE")) {
            index++;
        }
        return index + (isWord(index + 1, "IF") && isWord(index + 2, "NOT") ? 4 : 1);
    }

    /**
     * The text with this name for the table, written as it is given.
     */
    @NotNull
    String withName(@NotNull String scriptName) {
        int first = nameStart();
        int last = isPunct(first + 1, '.') ? first + 2 : first;
        return text.substring(0, tokens.get(first).start()) + scriptName + text.substring(tokens.get(last).end());
    }

    /**
     * The text without the COLLATE of this column. One in an expression stays.
     */
    @NotNull
    String withoutCollation(@NotNull String column) {
        List<int[]> ranges = new ArrayList<>();
        Item item = findColumn(column);
        if (item != null) {
            for (int k = item.first() + 1; k <= item.last(); k++) {
                if (isPunct(k, '(')) {
                    k = matchingClose(k);
                } else if (isWord(k, "COLLATE")) {
                    ranges.add(rangeOfClause(item, k, k + 1));
                    k++;
                }
            }
        }
        return cut(text, ranges);
    }

    /**
     * Whether the values of this column are computed and stored: SQLite adds only VIRTUAL ones to a saved table.
     */
    public boolean isStoredColumn(@NotNull String column) {
        Item item = findColumn(column);
        if (item != null) {
            for (int k = item.first() + 1; k <= item.last(); k++) {
                if (isPunct(k, '(')) {
                    k = matchingClose(k);
                    if (isWord(k + 1, "STORED")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * The definition of this column without its keys: SQLite adds no column with a PRIMARY KEY or UNIQUE to a saved table, and
     * a foreign key is a change of its own.
     *
     * @return null if there is no such column
     */
    @Nullable
    String getAddedColumn(@NotNull String column) {
        Item item = findColumn(column);
        if (item == null) {
            return null;
        }
        List<int[]> ranges = new ArrayList<>();
        for (int k = item.first() + 1; k <= item.last(); k++) {
            int end = -1;
            if (isPunct(k, '(')) {
                k = matchingClose(k);
            } else if (isWord(k, "PRIMARY") && isWord(k + 1, "KEY")) {
                end = isWord(k + 2, "ASC") || isWord(k + 2, "DESC") ? k + 2 : k + 1;
                end = conflictClauseEnd(end);
                end = isWord(end + 1, "AUTOINCREMENT") ? end + 1 : end;
            } else if (isWord(k, "UNIQUE")) {
                end = conflictClauseEnd(k);
            } else if (isWord(k, "REFERENCES")) {
                end = foreignKeyClauseEnd(k, item.last());
            }
            if (end > 0) {
                ranges.add(rangeOfClause(item, k, end));
                k = end;
            }
        }
        return cut(text.substring(0, tokens.get(item.last()).end()), ranges).substring(tokens.get(item.first()).start());
    }

    /**
     * The text with a table constraint added after the last part of the column list, on a line of its own if the parts
     * are on lines of their own.
     */
    @NotNull
    String addTableConstraint(@NotNull String declaration) {
        Item last = items.get(items.size() - 1);
        // The white space between the last part and the comma or parenthesis before it
        String separator = text.substring(tokens.get(last.first() - 1).end(), tokens.get(last.first()).start());
        String indent = separator.contains("\n") ? separator.substring(separator.lastIndexOf('\n')) : " ";
        int at = tokens.get(last.last()).end();
        return text.substring(0, at) + "," + indent + declaration + text.substring(at);
    }

    //////////////////////////////////////////////////////////
    // Structure

    private boolean splitItems() {
        if (!isWord(0, "CREATE")) {
            return false;
        }
        int open = -1;
        for (int i = 1; i < tokens.size(); i++) {
            if (isWord(i, "AS")) {
                return false;
            }
            if (isPunct(i, '(')) {
                open = i;
                break;
            }
        }
        if (open < 0) {
            return false;
        }
        closeIndex = matchingClose(open);
        if (closeIndex < 0 || closeIndex == open + 1) {
            return false;
        }
        int first = open + 1;
        for (int i = first; i < closeIndex; i++) {
            if (isPunct(i, '(')) {
                i = matchingClose(i);
            } else if (isPunct(i, ',')) {
                if (i == first) {
                    return false;
                }
                items.add(new Item(first, i - 1));
                first = i + 1;
            }
        }
        if (first >= closeIndex) {
            return false;
        }
        items.add(new Item(first, closeIndex - 1));
        return true;
    }

    /**
     * Text range of a whole table constraint with the comma before it (a table constraint always follows a column).
     */
    @NotNull
    private int[] rangeOfItem(int index) {
        return new int[]{tokens.get(items.get(index - 1).last()).end(), tokens.get(items.get(index).last()).end()};
    }

    /**
     * Text range of a column's clause from its keyword, or its {@code CONSTRAINT name}, with the space before it.
     */
    @NotNull
    private int[] rangeOfClause(@NotNull Item item, int first, int last) {
        int start = first - 2 > item.first() && isWord(first - 2, "CONSTRAINT") ? first - 2 : first;
        return new int[]{tokens.get(start - 1).end(), tokens.get(last).end()};
    }

    private int conflictClauseEnd(int end) {
        return isWord(end + 1, "ON") && isWord(end + 2, "CONFLICT") ? end + 3 : end;
    }

    @Nullable
    private Item findColumn(@NotNull String name) {
        for (Item item : items) {
            if (!isTableConstraintStart(item.first()) && name.equalsIgnoreCase(identifier(item.first()))) {
                return item;
            }
        }
        return null;
    }

    private boolean isTableConstraintStart(int index) {
        return isWord(index, "CONSTRAINT") || isWord(index, "PRIMARY") || isWord(index, "UNIQUE") || isWord(index, "CHECK")
            || isWord(index, "FOREIGN");
    }

    /**
     * Last token of {@code REFERENCES name [(columns)] {ON DELETE|UPDATE action | MATCH name} [[NOT] DEFERRABLE [INITIALLY x]]}.
     */
    private int foreignKeyClauseEnd(int references, int limit) {
        int end = references + 1;
        if (end + 1 <= limit && isPunct(end + 1, '(')) {
            end = matchingClose(end + 1);
        }
        while (true) {
            if (isWord(end + 1, "ON") && (isWord(end + 2, "DELETE") || isWord(end + 2, "UPDATE"))) {
                if (isWord(end + 3, "SET") || isWord(end + 3, "NO")) {
                    end += 4;
                } else {
                    end += 3;
                }
            } else if (isWord(end + 1, "MATCH")) {
                end += 2;
            } else {
                break;
            }
        }
        int deferrable = isWord(end + 1, "NOT") && isWord(end + 2, "DEFERRABLE") ? end + 2 : isWord(end + 1, "DEFERRABLE") ? end + 1 : -1;
        if (deferrable > 0) {
            end = deferrable;
            if (isWord(end + 1, "INITIALLY")) {
                end += 2;
            }
        }
        return Math.min(end, limit);
    }

    private int matchingClose(int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            if (isPunct(i, '(')) {
                depth++;
            } else if (isPunct(i, ')') && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    @NotNull
    private List<String> identifierList(int open, int close) {
        List<String> names = new ArrayList<>();
        for (int i = open + 1; i < close; i++) {
            if (!isPunct(i, ',')) {
                names.add(identifier(i));
            }
        }
        return names;
    }

    private static boolean sameNames(@NotNull List<String> names, @NotNull List<String> wanted) {
        if (names.size() != wanted.size()) {
            return false;
        }
        for (int i = 0; i < names.size(); i++) {
            if (!names.get(i).equalsIgnoreCase(wanted.get(i))) {
                return false;
            }
        }
        return true;
    }

    //////////////////////////////////////////////////////////
    // Tokens

    private boolean isWord(int index, @NotNull String word) {
        return index >= 0 && index < tokens.size() && tokens.get(index).kind() == Kind.WORD && tokenText(index).equalsIgnoreCase(word);
    }

    private boolean isPunct(int index, char c) {
        return index >= 0 && index < tokens.size() && tokens.get(index).kind() == Kind.PUNCT && text.charAt(tokens.get(index).start()) == c;
    }

    @NotNull
    private String tokenText(int index) {
        Token token = tokens.get(index);
        return text.substring(token.start(), token.end());
    }

    /**
     * The name a token stands for: quotes removed and doubled quotes undone (SQLite also takes a string literal as a name).
     */
    @NotNull
    private String identifier(int index) {
        if (index < 0 || index >= tokens.size()) {
            return "";
        }
        Token token = tokens.get(index);
        String value = tokenText(index);
        if (token.kind() == Kind.QUOTED || token.kind() == Kind.STRING) {
            char quote = value.charAt(0);
            String body = value.substring(1, value.length() - 1);
            return quote == '[' ? body : body.replace(String.valueOf(quote) + quote, String.valueOf(quote));
        }
        return token.kind() == Kind.WORD ? value : "";
    }

    @NotNull
    private static List<Token> tokenize(@NotNull String text) {
        List<Token> result = new ArrayList<>();
        int length = text.length();
        int i = 0;
        while (i < length) {
            char c = text.charAt(i);
            int start = i;
            Kind kind;
            if (Character.isWhitespace(c)) {
                while (i < length && Character.isWhitespace(text.charAt(i))) {
                    i++;
                }
                kind = Kind.SPACE;
            } else if (c == '-' && i + 1 < length && text.charAt(i + 1) == '-') {
                int eol = text.indexOf('\n', i);
                i = eol < 0 ? length : eol;
                kind = Kind.COMMENT;
            } else if (c == '/' && i + 1 < length && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                i = end < 0 ? length : end + 2;
                kind = Kind.COMMENT;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[') {
                char close = c == '[' ? ']' : c;
                i++;
                while (i < length) {
                    if (text.charAt(i) == close) {
                        // A doubled quote is part of the name or string ([…] has no escape)
                        if (close != ']' && i + 1 < length && text.charAt(i + 1) == close) {
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    i++;
                }
                kind = c == '\'' ? Kind.STRING : Kind.QUOTED;
            } else if (isWordChar(c)) {
                while (i < length && isWordChar(text.charAt(i))) {
                    i++;
                }
                kind = Kind.WORD;
            } else {
                i++;
                kind = Kind.PUNCT;
            }
            result.add(new Token(kind, start, i));
        }
        return result;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c > 0x7F;
    }
}
