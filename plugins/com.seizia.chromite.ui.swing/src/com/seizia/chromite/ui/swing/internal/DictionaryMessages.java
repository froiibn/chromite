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
package com.seizia.chromite.ui.swing.internal;

import org.eclipse.osgi.util.NLS;

/**
 * 테이블의 설명 열(사전) 대화상자의 화면 문구.
 *
 * 설계: 기능마다 묶음 하나를 두는 Swing 관례({@link GridVirtualMessages}와 같음, 다른 작업과 같은 파일을 고치지 않게)를 따른다. 영어가 기본
 * ({@code DictionaryMessages.properties}), 한국어는 {@code DictionaryMessages_ko.properties}이고 OS 언어로 고른다. 키 접두사는 {@code dict_}다.
 * {0} 자리표시자가 있는 값은 {@link NLS#bind}로만 쓰므로 작은따옴표를 두 번 쓴다('').
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 설명 열 대화상자(앱 변경 407, docs/chromite/swing-value-editors.md "설명 열")
 */
public class DictionaryMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.ui.swing.internal.DictionaryMessages"; //$NON-NLS-1$

    public static String dict_command;
    public static String dict_command_tip;
    public static String dict_title;
    public static String dict_reading;
    public static String dict_read_failed;
    public static String dict_col_column;
    public static String dict_col_type;
    public static String dict_missing;
    public static String dict_auto;
    public static String dict_auto_none;
    public static String dict_use_auto;
    public static String dict_choose;

    static {
        NLS.initializeMessages(BUNDLE_NAME, DictionaryMessages.class);
    }

    private DictionaryMessages() {
    }
}
