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
package com.seizia.chromite.tools.transfer.database;

import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLRowSecurity;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What the row security of a table means for its copy.
 *
 * 설계: 마법사의 요약(복사하기 전)과 전송의 결과(저장한 작업도)가 같은 글을 쓰도록 여기서 읽고 여기서 글로 만든다. 다시 만드는 대상은 지우기 전에
 * 읽어야 그 테이블의 행 보안을 안다. 원본이 쿼리이면 어느 테이블을 읽는지 묻지 않는다. 알 수 없다는 글은 로그에만 쓴다({@link #describeUnknown}):
 * SQL Server의 보통 로그인은 정책을 볼 권한이 없어, 화면에 쓰면 복사할 때마다 보이는 줄이 되고 나머지 글도 읽히지 않는다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1399, docs/chromite/swing-data-transfer.md "행 보안이 있는 테이블의 복사")
 *
 * @param source the name of the source table
 * @param target the name of the table it is copied to
 * @param lost   the target is a new table, and the source or the table it replaces has row security
 * @param hiding whether row security can hide rows of the source from the login that reads it
 */
public record CopiedRowSecurity(@NotNull String source, @NotNull String target, boolean lost, @NotNull SQLRowSecurity.Hiding hiding) {

    /**
     * Sends small queries to the source, and to the target when it is created again.
     */
    @NotNull
    public static List<CopiedRowSecurity> read(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Collection<DatabaseMappingContainer> mappings
    ) {
        List<CopiedRowSecurity> result = new ArrayList<>();
        for (DatabaseMappingContainer mapping : mappings) {
            if (mapping.getMappingType() == DatabaseMappingType.skip || !(mapping.getSource() instanceof DBSEntity table)
                || monitor.isCanceled()) {
                continue;
            }
            SQLRowSecurity security = SQLRowSecurity.read(monitor, table);
            boolean lost = mapping.hasNewTargetObject() && (security.enabled()
                || mapping.getMappingType() == DatabaseMappingType.recreate && mapping.getTarget() != null
                && SQLRowSecurity.read(monitor, mapping.getTarget()).enabled());
            if (lost || security.hiding() != SQLRowSecurity.Hiding.NO) {
                result.add(new CopiedRowSecurity(
                    DBUtils.getObjectFullName(table, DBPEvaluationContext.UI), mapping.getTargetName(), lost, security.hiding()));
            }
        }
        return result;
    }

    /**
     * One line for each thing to say, with the names of its tables.
     */
    @NotNull
    public static List<String> describe(@NotNull Collection<CopiedRowSecurity> tables) {
        Set<String> lost = new LinkedHashSet<>();
        Set<String> hidden = new LinkedHashSet<>();
        for (CopiedRowSecurity table : tables) {
            if (table.lost) {
                lost.add(table.target);
            }
            if (table.hiding == SQLRowSecurity.Hiding.POSSIBLE) {
                hidden.add(table.source);
            }
        }
        List<String> lines = new ArrayList<>();
        addLine(lines, DTMessages.data_transfer_row_security_lost, lost);
        addLine(lines, DTMessages.data_transfer_row_security_hides, hidden);
        return lines;
    }

    /**
     * For the log only.
     *
     * @return null when it is known for all tables
     */
    @Nullable
    public static String describeUnknown(@NotNull Collection<CopiedRowSecurity> tables) {
        List<String> names = tables.stream()
            .filter(table -> table.hiding == SQLRowSecurity.Hiding.UNKNOWN)
            .map(CopiedRowSecurity::source).distinct().toList();
        return names.isEmpty() ? null : NLS.bind(DTMessages.data_transfer_row_security_unknown, String.join(", ", names)); //$NON-NLS-1$
    }

    private static void addLine(@NotNull List<String> lines, @NotNull String message, @NotNull Set<String> names) {
        if (!names.isEmpty()) {
            lines.add(NLS.bind(message, String.join(", ", names))); //$NON-NLS-1$
        }
    }
}
