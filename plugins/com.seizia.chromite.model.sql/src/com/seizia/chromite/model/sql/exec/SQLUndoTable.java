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

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigInteger;
import java.sql.PreparedStatement;
import java.sql.SQLException;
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
 * - 2026-12-27 테이블을 가리키는 외래 키({@link #readReferrers})와 자기 참조의 ON DELETE 동작을 읽음. 그런 테이블의 DELETE를 거절하던 것은
 *   {@link SQLUndoChildRows}가 대신함 (작업 768)
 * - 2026-12-27 말없이 다른 값을 줄 수 있는 서버의 값을 모두 증명함({@link SQLUndoValueCheck}) (작업 850)
 * - 2026-12-27 거절의 이유를 {@link SQLUndoRefusedException.Reason}으로도 알림. 글은 그대로다 (작업 833)
 * - 2026-12-27 이 세션이 외래 키를 확인하지 않아도 선언된 키를 읽을 수 있게 함({@link #readDeclaredReferrers}): 데이터 비교의 스크립트는 다른
 *   세션에서 실행된다 (작업 833)
 */
abstract class SQLUndoTable {

    /**
     * Runs one SELECT in the session of the statement.
     */
    interface Reader {
        /**
         * @param parameters the texts for the question marks: a server that takes long to parse the query does it once for all tables
         */
        @NotNull
        List<String[]> read(@NotNull String text, @NotNull List<String> parameters) throws DBException;

        @NotNull
        default List<String[]> read(@NotNull String text) throws DBException {
            return read(text, List.of());
        }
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
     * @param maskable    the server may give another value than the one of the table without saying so
     *                    ({@link SQLUndoValueCheck}); the first expression is NULL for NULL only
     */
    record Codec(
        @NotNull List<String> expressions,
        @Nullable String size,
        boolean comparable,
        boolean maskable,
        @NotNull LiteralWriter writer
    ) {
        Codec(@NotNull List<String> expressions, @Nullable String size, boolean comparable, @NotNull LiteralWriter writer) {
            this(expressions, size, comparable, false, writer);
        }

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
            return new Codec(expressions, size, comparable, maskable, writer);
        }

        @NotNull
        Codec notComparable() {
            return new Codec(expressions, size, false, maskable, writer);
        }

        @NotNull
        Codec masked() {
            return new Codec(expressions, size, comparable, true, writer);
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
     * @param onDelete what the server does to the rows that refer to a deleted row: CASCADE, SET NULL and so on
     * @param onUpdate what it does to those that refer to a changed key
     */
    record SelfReference(
        @NotNull List<String> columns,
        @NotNull List<String> parentColumns,
        @NotNull String onDelete,
        @NotNull String onUpdate
    ) {
        boolean isUpdateCascade() {
            return onUpdate.startsWith("CASCADE");
        }
    }

    /**
     * A foreign key that points at a table, as the server enforces it in this session.
     *
     * @param id            tells the keys of one database apart
     * @param child         the parts of the name of the table that has it
     * @param parentName    the quoted name of the table that it refers to: a partition may have keys of its own pointing at it
     * @param certain       its rows can be found by comparing the columns as a query does
     */
    record ForeignKey(
        @NotNull String id,
        @NotNull List<String> child,
        @NotNull List<String> columns,
        @NotNull String parentName,
        @NotNull List<String> parentColumns,
        @NotNull String onDelete,
        @NotNull String onUpdate,
        boolean certain
    ) {
        boolean isDeleteCascade() {
            return onDelete.startsWith("CASCADE");
        }

        /**
         * Deleting a row that it refers to changes other rows.
         */
        boolean isDeleteAction() {
            return isAction(onDelete);
        }

        boolean isUpdateAction() {
            return isAction(onUpdate);
        }
    }

    // Set by the subclasses
    String database = "";
    String name = "";
    String fullName = "";
    // The name without quotes: the schema (SQL Server: the database before it) and the table
    List<String> parts = List.of();
    boolean triggers;
    // A statement that ends with an error may have changed rows all the same
    boolean failureMayChange;
    // PostgreSQL: the table is one of the partitions of another one
    boolean partition;
    // The topmost table that it is or belongs to, null when there are no partitions
    @Nullable
    String partitionRoot;
    // The number of rows of a DELETE includes those that a cascade of another row had deleted already
    boolean cascadedRowsCounted = true;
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
     * An expression that finds a row again in the same transaction, null when the values read are always those of the table.
     */
    @Nullable
    String getRowExpression() {
        return null;
    }

    /**
     * A number that the server can compute for the value of the table too. Only with {@link #getRowExpression}, as the next two.
     *
     * @param texts what the expressions of the codec gave
     */
    @NotNull
    BigInteger getChecksum(@NotNull Column column, @NotNull String[] texts) {
        return BigInteger.ZERO;
    }

    /**
     * The checksum of the value does not tell it apart from others: its first text has to be compared too.
     */
    boolean isComparedWhole(@NotNull Column column, @NotNull String[] texts) {
        return false;
    }

    /**
     * Compares the values read with those of the table.
     *
     * @return the columns that have others
     */
    @NotNull
    List<Column> findOtherValues(@NotNull Reader reader, @NotNull SQLUndoValueCheck.Batch batch) throws DBException {
        return List.of();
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
        @Nullable String onDelete,
        @Nullable String onUpdate,
        @NotNull KeyNames names
    ) {
        if (!key.equals(names.last)) {
            names.last = key;
            selfReferences.add(new SelfReference(new ArrayList<>(), new ArrayList<>(), getActionWord(onDelete), getActionWord(onUpdate)));
        }
        selfReferences.getLast().columns().add(column);
        selfReferences.getLast().parentColumns().add(parentColumn);
    }

    static boolean isAction(@NotNull String word) {
        return word.startsWith("CASCADE") || word.startsWith("SET");
    }

    /**
     * The table of a foreign key, by its name without quotes.
     */
    @NotNull
    final SQLUndoTable readTable(
        @NotNull SQLDialect dialect,
        @NotNull Reader reader,
        @NotNull List<String> parts,
        boolean update
    ) throws DBException {
        String fullName = getFullName(parts);
        return read(dialect, reader, new SQLAffectedRowsQuery.Target(fullName, fullName,
            parts.stream().map(part -> new SQLAffectedRowsQuery.Name(part, true)).toList(), update, null));
    }

    @NotNull
    final String getFullName(@NotNull List<String> parts) {
        return String.join(".", parts.stream().map(this::quote).toList());
    }

    @NotNull
    abstract String quote(@NotNull String name);

    /**
     * The foreign keys that point at a table of the same database and do something in this session, whatever their action is.
     *
     * @param parts as in {@link #parts}
     */
    @NotNull
    final List<ForeignKey> readReferrers(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        return isForeignKeyChecked(reader) ? readDeclaredReferrers(reader, parts) : List.of();
    }

    /**
     * Whether foreign keys do anything in this session. Another one may have the other setting.
     */
    boolean isForeignKeyChecked(@NotNull Reader reader) throws DBException {
        return true;
    }

    /**
     * {@link #readReferrers} for a statement that runs in another session: also when this one does not check foreign keys.
     */
    @NotNull
    final List<ForeignKey> readDeclaredReferrers(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        List<ForeignKey> keys = new ArrayList<>();
        for (String[] row : readReferrerRows(reader, parts)) {
            boolean certain = row[3] != null && row[4] != null && isTrue(row[7]);
            ForeignKey last = keys.isEmpty() ? null : keys.getLast();
            if (last == null || !last.id().equals(row[0])) {
                List<String> child = new ArrayList<>(parts.subList(0, parts.size() - 2));
                child.add(row[1]);
                child.add(row[2]);
                last = new ForeignKey(row[0], List.copyOf(child), new ArrayList<>(),
                    getFullName(row.length > 8 ? List.of(row[8], row[9]) : parts), new ArrayList<>(),
                    getActionWord(row[5]), getActionWord(row[6]), certain);
                keys.add(last);
            } else if (!certain && last.certain()) {
                last = new ForeignKey(last.id(), last.child(), last.columns(), last.parentName(), last.parentColumns(),
                    last.onDelete(), last.onUpdate(), false);
                keys.set(keys.size() - 1, last);
            }
            last.columns().add(row[3]);
            last.parentColumns().add(row[4]);
        }
        return keys;
    }

    /**
     * What {@link #readDeclaredReferrers} reads, one row for each column of a key, in the order of the keys: id, schema and name of
     * the child table, column, column referred to, ON DELETE, ON UPDATE, 1 when its rows can be found by comparing the two
     * columns; then, where a partition can be referred to by itself, schema and name of the table referred to.
     */
    @NotNull
    abstract List<String[]> readReferrerRows(@NotNull Reader reader, @NotNull List<String> parts) throws DBException;

    /**
     * The database says that this login may not see every table that refers to the given one.
     */
    boolean isReferrerHidden(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        return false;
    }

    /**
     * Whether {@code column = literal} means the same in a query of this session as in the script.
     */
    boolean isFoundInSession(@NotNull Column column) {
        return true;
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
        return readRow(reader, text, List.of());
    }

    @NotNull
    static String[] readRow(@NotNull Reader reader, @NotNull String text, @NotNull List<String> parameters) throws DBException {
        List<String[]> rows = reader.read(text, parameters);
        if (rows.size() != 1) {
            throw refuseTable();
        }
        return rows.getFirst();
    }

    /**
     * Binds a parameter of {@link Reader#read(String, List)}.
     */
    static void bind(@NotNull DBCStatement statement, int index, @NotNull String parameter) throws DBException {
        try {
            ((PreparedStatement) statement).setString(index + 1, parameter);
        } catch (SQLException e) {
            throw new DBCException("Can't bind the name of a table", e);
        }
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
        return new SQLUndoRefusedException(SQLUndoRefusedException.Reason.TABLE, ModelSQLMessages.model_sql_undo_refused_table, null);
    }

    @NotNull
    static SQLUndoRefusedException refuseDatabase() {
        return new SQLUndoRefusedException(SQLUndoRefusedException.Reason.DATABASE, ModelSQLMessages.model_sql_undo_refused_database, null);
    }

    @NotNull
    static SQLUndoRefusedException refuseSession(@NotNull String setting) {
        return new SQLUndoRefusedException(SQLUndoRefusedException.Reason.SESSION,
            NLS.bind(ModelSQLMessages.model_sql_undo_refused_session, setting), setting);
    }

    @NotNull
    static SQLUndoRefusedException refuseRowSecurity() {
        return new SQLUndoRefusedException(SQLUndoRefusedException.Reason.ROW_SECURITY,
            ModelSQLMessages.model_sql_undo_refused_row_security, null);
    }

    @NotNull
    static SQLUndoRefusedException refuseColumns(@NotNull List<Column> columns) {
        return new SQLUndoRefusedException(NLS.bind(ModelSQLMessages.model_sql_undo_refused_columns,
            String.join(", ", columns.stream().map(Column::name).toList())));
    }

    /**
     * The values read are not those of the table.
     */
    @NotNull
    static SQLUndoRefusedException refuseOtherValues(@NotNull List<Column> columns) {
        return new SQLUndoRefusedException(NLS.bind(ModelSQLMessages.model_sql_undo_refused_other_values,
            String.join(", ", columns.stream().map(Column::name).toList())));
    }
}
