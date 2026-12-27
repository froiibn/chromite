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
package com.seizia.chromite.model.admin.alerts;

/**
 * What the server alerts watch, for the notices that say which of them is not checked.
 *
 * 설계: 알림마다 필요한 권한과 실패가 따로라, 하나가 멈춰도 다른 것은 돈다. 이름은 UI 번들이 정한다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 세션 한도 (작업 816)
 * - 2026-12-28 디스크 공간 (작업 816)
 */
public enum ServerAlertKind {
    BLOCKED_SESSIONS,
    LONG_TRANSACTIONS,
    SESSION_LIMIT,
    DISK_SPACE
}
