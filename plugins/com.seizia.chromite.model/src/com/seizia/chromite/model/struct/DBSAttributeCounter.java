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
package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.exec.DBCSession;

import java.math.BigDecimal;

/**
 * A column that gets its number from a counter which numbers written by a statement don't move.
 * <p>
 * 설계: 어떤 서버는 문장이 준 번호를 카운터에 반영하지 않는다(PostgreSQL의 시퀀스, Oracle의 identity). 번호를 넣은 쪽이 그것을 알릴 수 있도록 드라이버가
 * 카운터를 쓰지 않고 읽어 주고, 고치는 문장을 글로 준다. 앱은 카운터를 바꾸지 않는다. 카운터가 스스로 따라가는 서버(SQL Server, MySQL)의 열은 이 인터페이스가
 * 필요 없다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1275, docs/chromite/swing-data-transfer.md "번호를 매기는 카운터")
 */
public interface DBSAttributeCounter {

    /**
     * @param next       the number it gives next, or a later one when the server tells no better
     * @param descending whether it counts down
     * @param correction the statement that moves it past the numbers in the table
     */
    record Counter(@NotNull BigDecimal next, boolean descending, @NotNull String correction) {

        /**
         * Whether the counter still comes to the number, or can.
         */
        public boolean isBehind(@NotNull BigDecimal number) {
            return descending ? number.compareTo(next) <= 0 : number.compareTo(next) >= 0;
        }
    }

    /**
     * Whether the column has such a counter, as far as it is known without asking the server.
     */
    boolean isCounted();

    /**
     * Reads the counter without taking a number from it.
     *
     * @return null when the server doesn't tell which counter it is
     */
    @Nullable
    Counter readCounter(@NotNull DBCSession session) throws DBException;

    /**
     * The largest number in the table, or the smallest one.
     *
     * @return null in an empty table, and when no index starts with the column: the whole table would be read
     */
    @Nullable
    BigDecimal readLastNumber(@NotNull DBCSession session, boolean smallest) throws DBException;
}
