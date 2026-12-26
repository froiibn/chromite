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

import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The table of an UPDATE or DELETE as an undo script needs it ({@link SQLUndoScript}): its full name, columns, keys, and how
 * each column's value is read and written. One subclass per database.
 *
 * 설계:
 * <ul>
 *     <li>카탈로그는 문장을 실행할 세션에서 직접 읽는다({@link SQLAffectedRowsPreview}의 트랜잭션·저장점·취소 규칙 안에서). 이름을 서버가 그 문장을 풀 때와
 *     똑같이 풀고(현재 스키마, search_path, 임시 테이블), 이 트랜잭션이 바꾼 테이블 정의도 보인다. 탐색기의 메타데이터는 다른 세션이 읽어 둔 것이라
 *     오래되었을 수 있다.</li>
 *     <li>값은 서버가 글로 바꾼 것을 읽는다. 드라이버의 날짜 클래스는 이 컴퓨터의 시간대를 거치고, 실수와 문자는 드라이버 설정에 따라 달라진다.
 *     글로 바꾸는 일이 값을 잃을 수 있는 형식은 되돌려 같은지 서버에서 함께 확인하고({@link Codec#expressions}의 두 번째 값),
 *     아니면 거절한다.</li>
 *     <li>리터럴은 세션 설정(날짜 형식, NLS, sql_mode, 시간대)에 따라 뜻이 달라지지 않는 것만 쓴다. 스크립트는 나중에 다른 세션에서 실행된다.</li>
 *     <li>증명한 형식만 받는다. 목록에 없는 형식의 열은 {@link Column#codec}이 null이고, 그 열이 필요한 스크립트는 만들지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 자기 참조의 ON UPDATE 동작을 읽음({@link SelfReference#onUpdate}): 참조된 열을 바꾸면 다른 행이 말없이 비워졌다
 * - 2026-12-27 조인이 키로 행을 이을 수 있는지({@link #isEqualOnlyToItself}) (작업 765)
 * - 2026-12-27 결과 표의 저장이 쓸 DELETE({@link #getDelete}), 생성된 키의 열({@link #generatedColumn}), 롤백되는 테이블인지
 *   ({@link #transactional}), 중복을 말없이 처리하는지({@link #conflictActions}) (작업 766)
 */
abstract class SQLUndoTable {

    /**
     * Runs one SELECT in the session of the statement.
     */
    interface Reader {
        @NotNull
        List<String[]> read(@NotNull String text) throws DBException;
    }

    interface LiteralWriter {
        /**
         * @param values what the expressions of the codec gave for a value that is not NULL
         * @param key    the literal is compared with the column, else assigned to it
         * @return null when this value can't be written exactly
         */
        @Nullable
        String write(@NotNull String[] values, boolean key);
    }

    /**
     * How the values of a column are read and written.
     *
     * @param expressions what the SELECT reads for a value, all texts or LOBs
     * @param size        an expression with the size of a value when the type has no small limit
     * @param comparable  {@code column = literal} finds exactly the row of this value
     */
    record Codec(@NotNull List<String> expressions, @Nullable String size, boolean comparable, @NotNull LiteralWriter writer) {

        @NotNull
        static Codec of(@NotNull String expression, @NotNull LiteralWriter writer) {
            return new Codec(List.of(expression), null, true, writer);
        }

        /**
         * @param check an expression that is 1 when the text read brings back the same value
         */
        @NotNull
        static Codec checked(@NotNull String expression, @NotNull String check, @NotNull LiteralWriter writer) {
            return new Codec(List.of(expression, "CASE WHEN " + check + " THEN 1 ELSE 0 END"), null, true,
                (values, key) -> "1".equals(values[1]) ? writer.write(values, key) : null);
        }

        @NotNull
        Codec sized(@NotNull String size) {
            return new Codec(expressions, size, comparable, writer);
        }

        @NotNull
        Codec notComparable() {
            return new Codec(expressions, size, false, writer);
        }
    }

    /**
     * @param written     takes a value in an INSERT and SET; not a generated or computed column
     * @param refreshed   the server sets it in every UPDATE that does not name it (MySQL {@code ON UPDATE CURRENT_TIMESTAMP})
     * @param codec       null when the type is not known to come back exactly
     */
    record Column(@NotNull String name, @NotNull String quotedName, boolean written, boolean refreshed, @Nullable Codec codec) {
    }

    /**
     * A unique key.
     *
     * @param identifying finds one row by its values: holds for all rows at any time, none of its columns takes NULL
     */
    record Key(@NotNull Set<String> columns, boolean identifying) {
    }

    /**
     * A foreign key of the table to itself.
     *
     * @param onUpdate what the server does to the rows that refer to a changed key: CASCADE, SET NULL and so on, empty for nothing
     */
    record SelfReference(@NotNull List<String> columns, @NotNull List<String> parentColumns, @NotNull String onUpdate) {
        boolean isUpdateCascade() {
            return onUpdate.startsWith("CASCADE");
        }
    }

    // Set by the subclasses
    String database = "";
    String name = "";
    String fullName = "";
    boolean triggers;
    // A statement that ends with an error may have changed rows all the same
    boolean failureMayChange;
    // A rollback undoes what a statement did to the table
    boolean transactional = true;
    // The server may skip a row or replace another one instead of refusing a duplicate
    boolean conflictActions;
    // The column that takes the one value a driver gives back for a new row without a name, null when there is none
    @Nullable
    String generatedColumn;
    final List<Column> columns = new ArrayList<>();
    // The primary key first
    final List<Key> keys = new ArrayList<>();
    final List<SelfReference> selfReferences = new ArrayList<>();

    /**
     * Reads the table that the statement changes.
     *
     * @throws SQLUndoRefusedException when no undo script can be made for it
     */
    @NotNull
    static SQLUndoTable read(@NotNull SQLDialect dialect, @NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target)
        throws DBException {
        SQLUndoTable table = switch (dialect.getDialectId()) {
            case "sqlserver" -> new SQLUndoTableSQLServer();
            case "postgresql" -> new SQLUndoTablePostgreSQL();
            case "oracle" -> new SQLUndoTableOracle();
            case "mysql" -> new SQLUndoTableMySQL();
            case "sqlite" -> new SQLUndoTableSQLite();
            default -> throw refuseDatabase();
        };
        table.load(reader, target);
        return table;
    }

    abstract void load(@NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target) throws DBException;

    /**
     * The column that a name of the statement means, null when it can't be told.
     */
    @Nullable
    abstract Column findColumn(@NotNull SQLAffectedRowsQuery.Name name);

    /**
     * Whether {@code a.column = b.column} over two readings of this table tells the values of a unique key apart as its
     * index does.
     */
    boolean isEqualOnlyToItself(@NotNull Column column) {
        return true;
    }

    @Nullable
    final Column findColumn(@NotNull String name) {
        for (Column column : columns) {
            if (column.name().equals(name)) {
                return column;
            }
        }
        return null;
    }

    @Nullable
    final Column findColumnIgnoreCase(@NotNull String name) {
        Column found = null;
        for (Column column : columns) {
            if (column.name().equals(name)) {
                return column;
            }
            if (column.name().equalsIgnoreCase(name)) {
                if (found != null) {
                    return null;
                }
                found = column;
            }
        }
        return found;
    }

    /**
     * Before the first INSERT, null when nothing is needed.
     */
    @Nullable
    String getInsertPrologue() {
        return null;
    }

    @Nullable
    String getInsertEpilogue() {
        return null;
    }

    @NotNull
    String getInsert(@NotNull List<Column> columns, @NotNull List<String> values) {
        return "INSERT INTO " + fullName + " (" + String.join(", ", columns.stream().map(Column::quotedName).toList()) + ") VALUES ("
            + String.join(", ", values) + ")";
    }

    @NotNull
    String getUpdate(
        @NotNull List<Column> columns,
        @NotNull List<String> values,
        @NotNull List<Column> keys,
        @NotNull List<String> keyValues
    ) {
        StringBuilder text = new StringBuilder("UPDATE ").append(fullName).append(" SET ");
        for (int i = 0; i < columns.size(); i++) {
            text.append(i == 0 ? "" : ", ").append(columns.get(i).quotedName()).append(" = ").append(values.get(i));
        }
        return text.append(getCondition(keys, keyValues)).toString();
    }

    @NotNull
    String getDelete(@NotNull List<Column> keys, @NotNull List<String> keyValues) {
        return "DELETE FROM " + fullName + getCondition(keys, keyValues);
    }

    @NotNull
    private static String getCondition(@NotNull List<Column> keys, @NotNull List<String> keyValues) {
        StringBuilder text = new StringBuilder(" WHERE ");
        for (int i = 0; i < keys.size(); i++) {
            text.append(i == 0 ? "" : " AND ").append(keys.get(i).quotedName()).append(" = ").append(keyValues.get(i));
        }
        return text.toString();
    }

    /**
     * An expression that finds a row again in the same transaction, null when {@link #checkRow} needs none.
     */
    @Nullable
    String getRowExpression() {
        return null;
    }

    /**
     * Checks the literals of one row on the server.
     *
     * @param row    the value of {@link #getRowExpression}
     * @param values the literals of the columns
     * @return the first column whose literal does not find the row, null when all do
     */
    @Nullable
    Column checkRow(@NotNull Reader reader, @NotNull String row, @NotNull List<Column> columns, @NotNull List<String> values)
        throws DBException {
        return null;
    }

    final void addKeyColumn(@NotNull String key, @NotNull String column, boolean identifying, @NotNull KeyNames names) {
        if (!key.equals(names.last)) {
            names.last = key;
            keys.add(new Key(new LinkedHashSet<>(), true));
        }
        Key last = keys.getLast();
        last.columns().add(column);
        if (!identifying && last.identifying()) {
            keys.set(keys.size() - 1, new Key(last.columns(), false));
        }
    }

    /**
     * The name of the key that {@link #addKeyColumn} added last.
     */
    static final class KeyNames {
        @Nullable
        private String last;
    }

    final void addSelfReferenceColumn(
        @NotNull String key,
        @NotNull String column,
        @NotNull String parentColumn,
        @Nullable String onUpdate,
        @NotNull KeyNames names
    ) {
        if (!key.equals(names.last)) {
            names.last = key;
            selfReferences.add(new SelfReference(new ArrayList<>(), new ArrayList<>(), getActionWord(onUpdate)));
        }
        selfReferences.getLast().columns().add(column);
        selfReferences.getLast().parentColumns().add(parentColumn);
    }

    /**
     * Refuses an ON DELETE action of the table's foreign key to itself: it deletes or changes rows that the condition of the
     * statement does not find.
     */
    static void checkSelfReferenceAction(@NotNull SQLAffectedRowsQuery.Target target, @Nullable String action) throws DBException {
        String word = getActionWord(action);
        if (!target.update() && (word.startsWith("CASCADE") || word.startsWith("SET"))) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_cascade);
        }
    }

    @NotNull
    private static String getActionWord(@Nullable String action) {
        return action == null ? "" : action.toUpperCase(Locale.ENGLISH).replace('_', ' ');
    }

    /**
     * The one row of a query of the catalog.
     */
    @NotNull
    static String[] readRow(@NotNull Reader reader, @NotNull String text) throws DBException {
        List<String[]> rows = reader.read(text);
        if (rows.size() != 1) {
            throw refuseTable();
        }
        return rows.getFirst();
    }

    /**
     * Refuses names whose quotes or characters would have to be read as the server does.
     */
    static void checkNames(@NotNull List<SQLAffectedRowsQuery.Name> names, int maxParts) throws DBException {
        if (names.isEmpty() || names.size() > maxParts) {
            throw refuseTable();
        }
        for (SQLAffectedRowsQuery.Name name : names) {
            if (!isSimpleName(name.text())) {
                throw refuseTable();
            }
        }
    }

    static boolean isSimpleName(@NotNull String name) {
        return !name.isEmpty() && name.codePoints().allMatch(c -> SQLUndoText.isVisible(c) && "\"'`[]\\".indexOf(c) < 0);
    }

    /**
     * Whether the name can be written in a script: the quote of the database can be doubled, other characters can't be
     * written another way.
     */
    static void checkWrittenName(@NotNull String name) throws DBException {
        if (!SQLUndoText.isPlain(name)) {
            throw refuseTable();
        }
    }

    static boolean isTrue(@Nullable String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value) || "t".equalsIgnoreCase(value) || "YES".equalsIgnoreCase(value)
            || "Y".equalsIgnoreCase(value);
    }

    static int toInt(@Nullable String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @NotNull
    static SQLUndoRefusedException refuseTable() {
        return new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_table);
    }

    @NotNull
    static SQLUndoRefusedException refuseDatabase() {
        return new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_database);
    }

    @NotNull
    static SQLUndoRefusedException refuseSession(@NotNull String setting) {
        return new SQLUndoRefusedException(NLS.bind(ModelSQLMessages.model_sql_undo_refused_session, setting));
    }

    @NotNull
    static SQLUndoRefusedException refuseColumns(@NotNull List<Column> columns) {
        return new SQLUndoRefusedException(NLS.bind(ModelSQLMessages.model_sql_undo_refused_columns,
            String.join(", ", columns.stream().map(Column::name).toList())));
    }
}
