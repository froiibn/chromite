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
package com.seizia.chromite.junit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 설계: {@code Mockito.RETURNS_DEEP_STUBS} 대신 쓰는 답이다. 정적 필드({@code DBWorkbench.platform})에 넣은 흉내 객체는 시험 스레드만 부르지
 * 않는다. 깊은 흉내는 부를 때마다 답을 "마지막 호출"에 기록하고 그 호출은 모든 스레드가 함께 쓰므로, 다른 스레드가 {@code getPreferenceStore}를
 * 부르는 사이에 시험이 부른 {@code isUnitTestMode}가 {@code DBPPreferenceStore}를 받았다(ClassCastException). 여기서는 기록하지 않고 메서드마다
 * 흉내 객체 하나를 직접 지닌다.
 * 다른 스레드가 볼 수 있게 된 뒤에는 {@code Mockito.when}으로 답을 바꾸지 않는다. 같은 기록을 쓰므로 바뀌는 값은 필드에서 읽게 한다.
 *
 * 변경 이력:
 * - 2026-12-30 만듦 (작업 1374, docs/chromite/regression-tests.md)
 */
public final class ThreadSafeDeepStubs implements Answer<Object> {
    private final Map<Method, Object> mocks = new ConcurrentHashMap<>();

    @Nullable
    @Override
    public Object answer(@NotNull InvocationOnMock invocation) throws Throwable {
        Object value = Mockito.RETURNS_DEFAULTS.answer(invocation);
        Class<?> type = invocation.getMethod().getReturnType();
        if (value != null || type.isPrimitive() || type.isArray() || Modifier.isFinal(type.getModifiers())) {
            return value;
        }
        return mocks.computeIfAbsent(invocation.getMethod(), method -> Mockito.mock(type, new ThreadSafeDeepStubs()));
    }
}
