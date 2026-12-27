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

import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Kind;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.State;
import com.seizia.chromite.model.sql.exec.SQLDataCompareDialect.Value;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads rows of a compared table again by their keys, for a script ({@link SQLDataCompareScript}).
 *
 * 설계:
 * <ul>
 *     <li>비교와 같은 세션 설정, 같은 식, 같은 트랜잭션 방식으로 읽는다. 다르게 읽으면 비교에서 다르던 값이 같아 보이거나 그 반대가 된다.</li>
 *     <li>WHERE는 테이블의 정렬 규칙으로 찾으므로 대소문자나 빈칸만 다른 키의 행도 올 수 있다. 키가 비교에서처럼 똑같은 행만 준다.</li>
 *     <li>가려진 값은 묶음마다 비교와 같은 방법으로 확인한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 */
final class SQLDataCompareKeyReader implements AutoCloseable {

    /**
     * Keys of one statement: a chain of OR may not be as long as a list of IN.
     */
    static final int MAX_KEYS = 100;
    // Before the width of the rows is known
    private static final int FIRST_FETCH_ROWS = 25;

    /**
     * @param texts the texts of the values as the server gave them
     */
    record Row(@NotNull Value[] values, @NotNull String[] texts) {
    }

    /**
     * Stands for a row whose key can't be written: whether it is there is not known.
     */
    static final Row UNKNOWN = new Row(new Value[0], new String[0]);

    private final SQLDataCompareSide side;
    private final SQLDataCompareDialect dialect;
    private final List<Column> columns;
    private final int keySize;
    private final SQLDataCompareSide.RowFormat format;
    private final DBCSession session;
    private final SQLUndoTable.Reader reader;
    private long size;
    private long maxRowSize;

    /**
     * @param columns those of the key first
     */
    SQLDataCompareKeyReader(@NotNull DBRProgressMonitor monitor, @NotNull SQLDataCompareSide side, @NotNull List<Column> columns, int keySize)
        throws DBException {
        this.side = side;
        this.dialect = side.dialect;
        this.columns = columns;
        this.keySize = keySize;
        this.format = new SQLDataCompareSide.RowFormat(dialect, columns);
        this.session = side.openSession(monitor);
        this.reader = SQLDataCompareSide.getReader(session);
        try {
            dialect.begin(session, reader);
        } catch (Throwable e) {
            close();
            throw e;
        }
    }

    /**
     * @param keys the values of the keys, of either table
     * @return the rows that are there, by {@link #getKey}
     */
    @NotNull
    Map<List<String>, Row> find(@NotNull List<Value[]> keys) throws DBException {
        Map<List<String>, Row> rows = new HashMap<>();
        List<String> conditions = new ArrayList<>();
        for (Value[] key : keys) {
            List<String> literals = new ArrayList<>();
            for (int i = 0; i < keySize; i++) {
                literals.add(dialect.write(columns.get(i), key[i].text(), key[i].type(), true));
            }
            if (literals.contains(null)) {
                rows.put(getKey(key), UNKNOWN);
            } else {
                conditions.add(keySize == 1 ? literals.getFirst() : getCondition(literals));
            }
        }
        if (conditions.isEmpty()) {
            return rows;
        }
        String condition = " WHERE " + (keySize == 1 ? "t." + columns.getFirst().quotedName() + " IN (" + String.join(", ", conditions) + ")"
            : String.join(" OR ", conditions));
        dialect.beginRows(columns.size());
        int fetchRows = maxRowSize == 0 ? FIRST_FETCH_ROWS : Math.min(MAX_KEYS, SQLDataCompareDialect.getFetchRows(maxRowSize));
        SQLDataCompareSide.execute(session, "SELECT " + format.getExpressions() + " FROM " + dialect.table.fullName + " t" + condition,
            List.of(), fetchRows, resultSet -> {
                while (resultSet.nextRow()) {
                    String[] texts = new String[columns.size()];
                    Value[] values = format.read(resultSet, texts);
                    long rowSize = SQLDataCompareSide.getSize(texts);
                    maxRowSize = Math.max(maxRowSize, rowSize);
                    size += rowSize;
                    if (size > SQLDataCompareScript.MAX_SIZE) {
                        throw SQLDataCompareScript.refuseSize();
                    }
                    if (isExactKey(values)) {
                        rows.put(getKey(values), new Row(values, texts));
                    }
                }
            });
        if (!dialect.findMasked(reader, columns, condition).isEmpty()) {
            throw SQLDataCompareDialect.refuse(ModelSQLMessages.model_sql_data_compare_refused_changed, side.label);
        }
        return rows;
    }

    @NotNull
    private String getCondition(@NotNull List<String> literals) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < keySize; i++) {
            parts.add("t." + columns.get(i).quotedName() + " = " + literals.get(i));
        }
        return "(" + String.join(" AND ", parts) + ")";
    }

    private boolean isExactKey(@NotNull Value[] row) {
        for (int i = 0; i < keySize; i++) {
            if (row[i].state() != State.EXACT) {
                return false;
            }
        }
        return true;
    }

    /**
     * Equal for the keys that the comparison takes as the same, in both tables.
     */
    @NotNull
    List<String> getKey(@NotNull Value[] row) {
        List<String> key = new ArrayList<>(keySize);
        for (int i = 0; i < keySize; i++) {
            String text = row[i].text();
            key.add(row[i].type() + ":" + (dialect.getType(columns.get(i)).kind() == Kind.NUMBER
                ? new BigDecimal(text.trim()).stripTrailingZeros().toString() : text));
        }
        return key;
    }

    @Override
    public void close() {
        SQLDataCompareSide.endTransaction(session);
        session.close();
    }
}
