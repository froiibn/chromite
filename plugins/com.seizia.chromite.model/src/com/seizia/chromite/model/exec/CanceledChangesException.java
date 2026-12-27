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
package com.seizia.chromite.model.exec;

import org.jkiss.dbeaver.DBException;

/**
 * The user canceled a list of statements after some of them were applied for good: in auto-commit, or in a database that
 * commits DDL by itself. A cancel that left nothing in the database is a
 * {@link com.seizia.chromite.runtime.DBInterruptedException}.
 *
 * 설계: {@code DBInterruptedException}의 하위 형식으로 두지 않는다. 오류 창은 그 형식을 "사용자의 취소"로 보고 아무것도 보이지 않는데,
 * 여기서는 데이터베이스에 남은 문장을 알려야 한다. 문장 대신 수만 담는다: 보안 창의 문장에는 암호가 있을 수 있고, 가린 글은
 * 스크립트를 보인 쪽이 만든다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 836, docs/chromite/swing-security.md "실행 중 취소")
 * - 2026-12-27 {@code model.admin}에서 옮김: 작업 스케줄러의 실행(드라이버 번들)도 던지는데 그 번들은 {@code model.admin}에 의존할 수 없다
 *   (작업 838, docs/chromite/swing-job-schedulers.md "실행 중 취소")
 * - 2026-12-27 {@link #isNextUnknown}: 취소된 문장이 적용되었는지 모를 때는 적용한 것이 없어도 던짐
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 */
public final class CanceledChangesException extends DBException {
    private final int appliedCount;
    private final boolean nextUnknown;

    /**
     * @param appliedCount how many statements stay applied, from the start of the list
     */
    public CanceledChangesException(int appliedCount) {
        this(appliedCount, false);
    }

    /**
     * @param nextUnknown the cancel stopped the statement after them, and it is not known whether it was applied
     */
    public CanceledChangesException(int appliedCount, boolean nextUnknown) {
        super("Canceled after " + appliedCount + " statement(s) were applied"); //$NON-NLS-1$ //$NON-NLS-2$
        this.appliedCount = appliedCount;
        this.nextUnknown = nextUnknown;
    }

    public int getAppliedCount() {
        return appliedCount;
    }

    public boolean isNextUnknown() {
        return nextUnknown;
    }
}
