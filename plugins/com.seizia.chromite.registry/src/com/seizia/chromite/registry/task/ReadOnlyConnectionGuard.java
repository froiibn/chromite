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
package com.seizia.chromite.registry.task;

import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.model.task.DBTTaskHandler;
import com.seizia.chromite.model.task.DBTTaskInfoCollector;
import com.seizia.chromite.model.task.DBTTaskType;
import com.seizia.chromite.registry.internal.RegistryMessages;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

/**
 * Refuses work that changes the database on a read-only connection, or outside the write hours of its type, before anything of it starts (no tool process, no
 * statement).
 *
 * 설계: 연결 설정의 "읽기 전용 연결"은 JDBC {@code setReadOnly}로만 걸려, 따로 접속하는 네이티브 도구(psql, mysql, sqlplus, pg_restore)는
 * 막지 못하고 SQL Server·Oracle 드라이버는 무시하거나 강제하지 않는다(docs/chromite/swing-sql-exec-safety.md). 그래서 시작하기 전에
 * Chromite가 거절한다.
 * <ul>
 *     <li>작업(task): 작업 형식의 {@code requiresMutability} 속성({@link TaskTypeDescriptor#requiresMutableDatabase()}, plugin.xml)이
 *     데이터베이스를 바꾸는 형식을 정한다. 코드에 작업 ID를 적지 않는다. 작업의 연결은 처리기가 저장된 설정에서 알려 준다
 *     ({@link DBTTaskInfoCollector}, 연결하지 않음). 연결을 알려 주지 않는 처리기의 작업은 여기서 판단할 수 없어 그대로 실행된다.</li>
 *     <li>작업 실행기를 거치지 않는 일(SQL Server 복원, 유지 관리 대화상자의 바꾸는 동작)은 {@link #checkWritable}을 직접 부른다.</li>
 *     <li>거절 문구는 쿼리 창의 읽기 전용 거절(앱 변경 213, {@code ModelSQLMessages.model_sql_exec_read_only_refused})과 같은 꼴이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-02 최초 작성: 읽기 전용 연결에서 네이티브 도구 작업·복원·유지 관리가 데이터베이스를 바꾸던 것을 막음(앱 변경 226,
 *   docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 작업 거절")
 * - 2026-12-05 주석만: 쿼리 창 거절 글의 키 이름을 고침(글이 model.sql로 옮겨짐, 앱 변경 234)
 * - 2026-12-26 {@link #checkWritable}이 연결 유형의 쓰기 허용 시간 밖도 거절. 읽기 전용과 같은 일을 같은 곳에서 막는다
 *   (작업 722, docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 회사 정책으로 읽기 전용인 연결은 정책을 말하는 글로 거절 (작업 738, docs/chromite/company-policy.md)
 */
public final class ReadOnlyConnectionGuard {

    private ReadOnlyConnectionGuard() {
    }

    /**
     * Refuses work that changes the database when the connection is read-only or it is outside the write hours of its type
     * ({@link DBPWriteHours}). Called before the work starts, so that work begun inside the hours is not cut off.
     *
     * @throws DBException the connection takes no writes now
     */
    public static void checkWritable(@NotNull DBPDataSourceContainer container) throws DBException {
        if (container.isConnectionReadOnly()) {
            String policyRefusal = DBPCompanyPolicy.getReadOnlyRefusal(container);
            throw new DBException(policyRefusal != null ? policyRefusal : RegistryMessages.task_read_only_refused);
        }
        String hoursRefusal = DBPWriteHours.getRefusal(container);
        if (hoursRefusal != null) {
            throw new DBException(hoursRefusal);
        }
    }

    /**
     * Refuses a run of a task whose type changes the database when a connection its handler names takes no writes now.
     *
     * @throws DBException a connection of the task is read-only or outside its write hours
     */
    public static void checkTask(@NotNull DBTTask task, @NotNull DBTTaskHandler handler) throws DBException {
        if (!requiresMutableDatabase(task.getType()) || !(handler instanceof DBTTaskInfoCollector collector)) {
            return;
        }
        DBTTaskInfoCollector.TaskInformation information = new DBTTaskInfoCollector.TaskInformation();
        collector.collectTaskInfo(task, information);
        for (DBPDataSourceContainer container : information.getDataSources()) {
            checkWritable(container);
        }
    }

    /**
     * Tasks of the type change the database ({@code requiresMutability} of the task type).
     */
    public static boolean requiresMutableDatabase(@NotNull DBTTaskType type) {
        return type instanceof TaskTypeDescriptor descriptor && descriptor.requiresMutableDatabase();
    }
}
