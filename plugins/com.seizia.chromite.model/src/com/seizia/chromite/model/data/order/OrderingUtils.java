/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.data.order;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDRowIdentifier;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;

import java.util.List;

/**
 * Utilities for applying default ordering in a non-UI layer.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 키 열의 이름을 서버에 있는 열의 이름으로 쌈. 이름이 {@code "v"}인 키 열 대신 열 {@code v}로 정렬했다 (작업 869,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public final class OrderingUtils {
    private static final Log log = Log.getLog(OrderingUtils.class);

    private OrderingUtils() {
        // no instances
    }

    public static boolean addOrderingOnClientSide(
        @NotNull DBDDataFilter dataFilter,
        @Nullable DBDRowIdentifier rowIdentifier,
        @NotNull OrderingPolicy policy
    ) {
        if (policy == OrderingPolicy.DEFAULT) {
            return false;
        }

        if (rowIdentifier == null || rowIdentifier.isIncomplete()) {
            return false;
        }

        for (DBDAttributeBinding binding : rowIdentifier.getAttributes()) {
            DBDAttributeConstraint constraint = dataFilter.getConstraint(binding);
            if (constraint != null) {
                constraint.setOrderPosition(dataFilter.getMaxOrderingPosition() + 1);
                constraint.setOrderDescending(policy == OrderingPolicy.PRIMARY_KEY_DESC);
            }
        }
        return true;
    }


    public static void addOrderingOnServerSide(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity entity,
        @NotNull DBDDataFilter dataFilter,
        @NotNull OrderingPolicy policy
    ) {
        if (!entity.getDataSource().getSQLDialect().supportsOrderByIndex() || policy == OrderingPolicy.DEFAULT) {
            return;
        }

        List<? extends DBSEntityAttribute> attrs = List.of();
        try {
            attrs = DBUtils.getBestTableIdentifier(monitor, entity);
        } catch (DBException exception) {
            log.warn("Can't get table identifier", exception);
        }

        if (attrs.isEmpty()) {
            return;
        }
        dataFilter.setOrder(String.join(",", attrs.stream()
            .map(attr -> DBUtils.getQuotedIdentifier(entity.getDataSource(), attr))
            .toList()) + " " + (policy == OrderingPolicy.PRIMARY_KEY_DESC ? "DESC" : "ASC"));
    }
}
