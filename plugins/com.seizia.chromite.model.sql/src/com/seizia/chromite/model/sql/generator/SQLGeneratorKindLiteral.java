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
package com.seizia.chromite.model.sql.generator;

/**
 * A data type that says whether the literal of its data kind is one of its values: {@code false} for a boolean, {@code 0} for a
 * number, {@code ''} for a string. {@link SQLGeneratorBase#appendDefaultValue} writes that literal as the placeholder of a
 * column without a value, and {@code NULL} where the column's data type says no.
 *
 * 설계: 데이터 종류는 형식보다 거칠어서 종류만으로는 리터럴이 그 형식의 값인지 알 수 없다. PostgreSQL enum은 문자열 종류지만 {@code ''}를
 * 거절하고, 비트 문자열(bit, varbit)은 숫자 종류지만 {@code 0}을 거절한다. 형식을 아는 것은 데이터베이스 모델이라 형식이 직접 답한다.
 * 이 인터페이스가 없는 형식은 전처럼 종류의 리터럴을 쓴다.
 *
 * 변경 이력:
 * - 2026-12-19 최초 작성: PostgreSQL enum·비트 문자열 열의 INSERT·UPDATE·DELETE 틀이 실행되지 않던 문제
 *   (결함 475, docs/chromite/swing-explorer-object-actions.md "SQL 생성 틀이 실행되도록")
 */
public interface SQLGeneratorKindLiteral {

    /**
     * Whether the literal of the type's data kind ({@code false}, {@code 0}, {@code ''}) is a value of this type.
     */
    boolean takesKindLiteral();
}
