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
package com.seizia.chromite.ext.mimer.edit;

import com.seizia.chromite.ext.mimer.model.MimerModuleRoutine;
import com.seizia.chromite.model.impl.edit.AbstractObjectManager;

/**
 * The object manager of a routine declared in a Mimer SQL module: no maker, editor or renamer.
 *
 * 설계: 객체 관리자 등록은 객체 클래스에 정확히 맞는 관리자를 상위 클래스의 관리자보다 먼저 고른다({@code ObjectManagerRegistry}). 이
 * 관리자가 없으면 상위 클래스 {@code GenericProcedure}의 {@code GenericProcedureManager}(ext.generic)가 이어받아 개체 탐색기에 Delete가
 * 나오고, 그 지우기 글은 모듈의 루틴 하나를 가리키는 {@code DROP PROCEDURE|FUNCTION 스키마.이름(인수 형식)}이다. Mimer SQL은 모듈을 만든 뒤
 * 루틴을 모듈에 더하거나 빼지 못하고, 모듈의 루틴은 {@code DROP MODULE}로 모듈과 함께 지워진다({@link MimerModuleRoutine}). 그래서 이 루틴을
 * 바꾸는 명령이 해당하지 않는다. 모듈 지우기는 {@link MimerModuleManager}가, 따로 만든 루틴은 {@link MimerProcedureManager}가 맡는다.
 *
 * 변경 이력:
 * - 2026-12-21 최초 작성(결함 670, docs/chromite/model-fixes.md "Mimer 모듈 안의 루틴 지우기")
 */
public class MimerModuleRoutineManager extends AbstractObjectManager<MimerModuleRoutine> {
}
