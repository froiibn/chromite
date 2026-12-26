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
package com.seizia.chromite.model.runtime;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;

import java.util.function.Consumer;

/**
 * Abstract Database Job
 *
 * 변경 이력:
 * - 2026-12-27 취소를 받은 객체가 나중에 보내다 실패하면 부를 처리기({@link #getLateErrorHandler}): 다른 세션의 읽기 때문에 미룬 취소는
 *   {@code cancelBlock}이 돌아온 뒤에 보낸다. {@link DBRBlockingObject}의 구현이 여러 번들에 있어 그 인터페이스를 바꾸지 않고 스레드에 둔다.
 *   {@link DBException}은 뜻 없는 "Cancel error"로 싸지 않음: 이제 사용자에게 보인다 (작업 787,
 *   docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 */
public class BlockCanceler
{
    private static final Log log = Log.getLog(BlockCanceler.class);
    private static final ThreadLocal<Consumer<Throwable>> LATE_ERROR_HANDLER = new ThreadLocal<>();

    public static void cancelBlock(@NotNull DBRProgressMonitor monitor, @NotNull DBRBlockingObject block) throws DBException {
        cancelBlock(monitor, block, null);
    }

    /**
     * @param lateErrorHandler called when the block took the cancel but sends it later, and that fails
     */
    public static void cancelBlock(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBRBlockingObject block,
        @Nullable Consumer<Throwable> lateErrorHandler
    ) throws DBException {
        final Thread thread = Thread.currentThread();
        final String threadOldName = thread.getName();
        thread.setName("Operation cancel [" + block + "]");
        LATE_ERROR_HANDLER.set(lateErrorHandler);
        try {
            block.cancelBlock(monitor, block.getBlockThread());
        } catch (Throwable e) {
            if (e instanceof RuntimeException || e instanceof DBException) {
                throw e;
            }
            throw new DBException("Cancel error", e);
        } finally {
            LATE_ERROR_HANDLER.remove();
            thread.setName(threadOldName);
        }
    }

    /**
     * For a {@link DBRBlockingObject#cancelBlock} that does not send its cancel yet: the handler of the cancel in progress on
     * the current thread, to call if it fails later.
     */
    @Nullable
    public static Consumer<Throwable> getLateErrorHandler() {
        return LATE_ERROR_HANDLER.get();
    }

}
