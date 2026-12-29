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
package com.seizia.chromite.model.runtime;

import org.jkiss.code.NotNull;

/**
 * Lets the lists of database objects read an object that another connection created after they were read: that one object by
 * its name. Only a short list that can't read one object by its name (databases, schemas) is read again.
 *
 * 설계: {@link LocalCacheProgressMonitor}의 반대다. 이름이 목록에 없으면 보통은 없는 개체로 답한다. 자동완성과 이름 강조는 없는 이름을 끊임없이
 * 묻기 때문이다. 서버에 있는 것이 확실한 이름(방금 실행한 쿼리가 읽은 테이블)을 묻는 쪽만 이 모니터로 묻는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1011, docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과")
 * - 2026-12-29 데이터베이스와 스키마의 짧은 목록은 다시 읽음 (작업 1183, 같은 문서)
 */
public class MissingObjectReadMonitor extends ProxyProgressMonitor {

    public MissingObjectReadMonitor(@NotNull DBRProgressMonitor original) {
        super(original);
    }

    @Override
    public boolean isMissingObjectReadAllowed() {
        return true;
    }
}
