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

/**
 * A value handler whose values are bit strings: texts of 0 and 1.
 *
 * 설계: 비트 열은 형식의 이름으로만 알 수 있었는데, 비트 형식이 바탕인 도메인(PostgreSQL)은 자기 이름을 가진다. 도메인을 푸는 것은 드라이버만 알고, 그
 * 결과로 값 처리기를 고르므로 처리기가 말한다.
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 1105, docs/chromite/swing-data-transfer.md "비트 형식이 바탕인 도메인")
 */
public interface DBDBitStringValueHandler extends DBDValueHandler {
}
