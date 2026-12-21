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
package com.seizia.chromite.ext.mimer.model;

import com.seizia.chromite.model.meta.IPropertyValueTransformer;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * The value transformer of a Mimer SQL name that is not an identifier: the statement writes it as a string literal
 * (a databank file in {@code ADD FILE '<name>'}, an OS user in {@code ADD OS_USER '<name>'}), so the typed text is
 * kept as it is.
 *
 * 설계: Swing의 New … 이름 대화상자는 이름 속성이 값 변환기를 선언하지 않으면 그 이름을 식별자로 보고
 * 따옴표 없는 이름의 대소문자(Mimer는 대문자)로 바꾼다. 파일 이름과 OS 사용자 이름은 대소문자가 다르면 다른 파일, 다른 사용자이므로 이름
 * 속성에 이 변환기를 선언해 입력한 그대로 둔다. 종류 목록을 화면 쪽에 두지 않고 모델이 스스로 알린다.
 *
 * 변경 이력:
 * - 2026-12-21 최초 작성: 데이터뱅크의 New File…과 사용자의 New Authorization…이 이름을 대문자로 바꾸던 것(결함 680,
 *   docs/chromite/swing-create-objects.md "식별자가 아닌 이름")
 */
public class MimerLiteralNameTransformer implements IPropertyValueTransformer<DBSObject, String> {

    @Nullable
    @Override
    public String transform(@NotNull DBSObject object, @Nullable String value) {
        return value;
    }
}
