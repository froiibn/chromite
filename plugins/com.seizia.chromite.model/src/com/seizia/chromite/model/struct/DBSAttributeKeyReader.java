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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * An entity whose attributes do not tell by themselves whether they are in a key.
 *
 * 설계: 열 아이콘의 열쇠는 그릴 때(EDT) 캐시만 보고 정한다. 열과 함께 키를 읽지 않는 드라이버의 테이블이 이것을 구현하고, 내비게이터가 열
 * 목록을 노드로 만들기 전에 백그라운드에서 부른다({@code DBNDatabaseNode}). 열 읽기({@code getAttributes}) 안에서 읽지 않는 것은 자동 완성과
 * 스키마 전체의 열 읽기도 그 길을 쓰기 때문이다. 그런 읽기는 키를 보이지 않는다.
 *
 * 변경 이력:
 * - 2026-12-26 만듦 (작업 755, docs/chromite/column-key-icons.md)
 */
public interface DBSAttributeKeyReader {

    /**
     * Reads what the key marks of the attributes need, for this entity only, unless it is known already.
     */
    void readAttributeKeys(@NotNull DBRProgressMonitor monitor) throws DBException;

}
