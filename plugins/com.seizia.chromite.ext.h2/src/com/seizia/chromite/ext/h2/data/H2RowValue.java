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
package com.seizia.chromite.ext.h2.data;

import org.jkiss.code.NotNull;

import java.sql.ResultSet;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A ROW value of H2.
 *
 * 설계: 글(String)로 두면 다른 DB의 글과 구별되지 않아, SQL을 만들 때 아무 글이나 식으로 쓰게 된다. SQL은 드라이버가 준 행에서
 * 만들고, 행의 배열을 보낼 때도 그 행을 쓴다.
 * 행을 읽으면 커서가 움직인다. 표가 가진 행을 SQL 만들기, 내보내기, 저장이 다른 스레드에서 함께 읽을 수 있으므로 {@link #lock}을 잡고 읽는다. synchronized가 아닌 것은
 * 배열을 보낼 때 그 모든 행을 한꺼번에 잡아야 하기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 909, docs/chromite/swing-data-transfer.md "H2의 JSON과 ROW")
 *
 * @param driverValue the row as the driver gives it
 * @param text        the value as it is shown: {@code ROW (1, 'a')}
 * @param lock        held while the driver's row is read
 */
public record H2RowValue(@NotNull ResultSet driverValue, @NotNull String text, @NotNull ReentrantLock lock) {

    public H2RowValue(@NotNull ResultSet driverValue, @NotNull String text) {
        this(driverValue, text, new ReentrantLock());
    }

    @NotNull
    @Override
    public String toString() {
        return text;
    }
}
