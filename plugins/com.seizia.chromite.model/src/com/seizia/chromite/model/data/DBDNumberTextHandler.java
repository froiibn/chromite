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
package com.seizia.chromite.model.data;

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.math.BigDecimal;
import java.util.function.Function;

/**
 * A value handler whose values are numbers in a text form of the server, such as the money of PostgreSQL.
 *
 * 설계: 표와 내보내기는 서버의 글을 그대로 보인다. 다른 DB의 수 열에 넣을 때만 수가 필요하고, 글을 읽는 방법은 세션마다 다르다.
 *
 * 변경 이력:
 * - 2026-12-29 새로 만듦 (작업 909, docs/chromite/swing-data-transfer.md "PostgreSQL의 money")
 */
public interface DBDNumberTextHandler {

    /**
     * How the texts that this session reads are numbers. May ask the server, so once for many values.
     *
     * @return gives null for a text it can't read; null if the server's form is not known
     */
    @Nullable
    Function<String, BigDecimal> getNumberReader(@NotNull DBCSession session) throws DBCException;
}
