/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.data.aggregate;

import java.util.ArrayList;
import java.util.List;

/**
 * Mode
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 글로 집계하면 글을 수로 읽지 않음({@link FunctionMin}과 같은 규칙). "001"이 "1"이 되고 "1e5"와 "100000"이 같은 값이었다
 *   (작업 1287, docs/chromite/swing-grid-navigation.md "집계 패널")
 */
public class FunctionMode implements IAggregateFunction {

    private final List<Object> cache = new ArrayList<>();

    @Override
    public boolean accumulate(Object value, boolean aggregateAsStrings) {
        if (!aggregateAsStrings) {
            Number num = FunctionNumeric.getNumeric(value);
            if (num != null) {
                value = num;
            }
        }
        if (value != null) {
            cache.add(value);
            return true;
        }
        return false;
    }

    @Override
    public Object getResult(int valueCount) {
        Object maxValue = null;
        int maxCount = 0;

        for (int i = 0; i < cache.size(); ++i) {
            int count = 0;
            for (int j = 0; j < cache.size(); ++j) {
                if (cache.get(j).equals(cache.get(i))) {
                    count++;
                }
            }
            if (count > maxCount) {
                maxCount = count;
                maxValue = cache.get(i);
            }
        }
//        if (maxCount <= 1) {
//            return null;
//        }
        return maxValue;
    }
}
