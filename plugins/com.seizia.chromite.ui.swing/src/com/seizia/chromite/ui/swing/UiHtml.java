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
package com.seizia.chromite.ui.swing;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.plaf.basic.BasicHTML;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which texts Swing may read as HTML: only the app's own, marked with {@link #own}. Every other text is shown as it is.
 *
 * 설계: Swing은 {@code <html>}로 시작하는 글을 어느 라벨, 단추, 도구 설명에서든 HTML로 읽고, 그 안의 그림을 그릴 때 불러온다. 앱이 보이는 글은 대부분
 * 밖에서 온다(셀 값, 개체 이름, 서버 메시지, 파일, 모델의 글). 보이는 자리마다 끄면 새 자리를 만들 때 빠지므로, 라벨과 도구 설명의 UI
 * ({@link ChromiteTextUI})가 모두 끄고 앱의 글만 여기서 연다.
 * 여는 표시는 컴포넌트가 아니라 글에 둔다. 표와 목록의 렌더러는 한 컴포넌트로 앱의 HTML과 밖의 글을 번갈아 보인다. 표시는 문자열 객체 자체를 약하게
 * 기억하는 것이라 글의 내용으로는 흉내 낼 수 없고, 잘라 내거나 이어 붙인 새 문자열에는 남지 않는다(다시 {@link #own}을 부른다).
 * 앱의 HTML에 넣는 밖의 글은 넣는 곳에서 이스케이프한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1157, docs/chromite/outside-text.md)
 */
final class UiHtml {

    // Read by BasicHTML and by FlatLaf before they make a view of a text
    private static final String DISABLE = "html.disable"; //$NON-NLS-1$

    private static final Set<Key> own = ConcurrentHashMap.newKeySet();
    private static final ReferenceQueue<String> collected = new ReferenceQueue<>();

    private UiHtml() {
    }

    /**
     * Marks the app's own HTML. Texts from outside in it must be escaped already.
     *
     * @return the same string: only this object is read as HTML, not another one with the same characters
     */
    @NotNull
    static String own(@NotNull String html) {
        for (Object key = collected.poll(); key != null; key = collected.poll()) {
            own.remove(key);
        }
        own.add(new Key(html, collected));
        return html;
    }

    static boolean isOwn(@Nullable String text) {
        return text != null && own.contains(new Key(text, null));
    }

    /**
     * Before a component whose text may be the app's HTML takes a text: lets Swing read it as HTML or not.
     */
    static void apply(@NotNull JComponent component, @Nullable String text) {
        if (BasicHTML.isHTMLString(text)) {
            component.putClientProperty(DISABLE, isOwn(text) ? null : Boolean.TRUE);
        }
    }

    /**
     * For a component that never shows HTML.
     */
    static void disable(@NotNull JComponent component) {
        component.putClientProperty(DISABLE, Boolean.TRUE);
    }

    /**
     * For a component whose texts are all HTML of a library that escapes what it puts in.
     */
    static void enable(@NotNull JComponent component) {
        component.putClientProperty(DISABLE, null);
    }

    // The string object, not its characters
    private static final class Key extends WeakReference<String> {
        private final int hash;

        Key(@NotNull String text, @Nullable ReferenceQueue<String> queue) {
            super(text, queue);
            hash = System.identityHashCode(text);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            String text = get();
            return text != null && other instanceof Key key && key.get() == text;
        }
    }
}
