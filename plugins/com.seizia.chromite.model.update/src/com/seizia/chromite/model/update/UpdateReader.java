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
package com.seizia.chromite.model.update;

import org.jkiss.code.NotNull;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * Reads files that may lie on a share.
 *
 * 설계: 죽은 공유에서 파일 하나를 여는 데 몇 분이 걸릴 수 있고, 그 기다림은 인터럽트로도 끝나지 않는다. 그래서 읽기는 늘 여기서 만든 스레드가 하고,
 * 부른 스레드(업데이터)는 답이 없으면 그 스레드를 버리고 돌아온다. 버린 스레드는 데몬이라 프로세스를 붙잡지 않고, 깨어나면 한 일을 스스로 지운다.
 * 하나의 읽개는 앞의 읽기가 아직 걸려 있으면 새로 시작하지 않는다: 죽은 공유에 한 시간마다 스레드가 쌓이면 안 된다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1444, docs/chromite/auto-update.md "회사 폴더")
 */
final class UpdateReader {

    private static final String THREAD_NAME = "Chromite update reader"; //$NON-NLS-1$
    private static final long POLL_MS = 100;
    // A read that is not stuck ends within this after it was given up, and lets its file go
    private static final long ENDING_MS = 200;

    interface Work<T> {
        T read(@NotNull Progress progress) throws IOException;
    }

    /**
     * What a read has received, and whether anybody still waits for it.
     */
    static final class Progress {
        private volatile long bytes;
        private volatile long lastAt = System.nanoTime();
        private volatile boolean givenUp;

        void received(long received) {
            bytes = received;
            lastAt = System.nanoTime();
        }

        boolean isGivenUp() {
            return givenUp;
        }
    }

    private FutureTask<?> last;

    /**
     * Runs {@code work} on a thread of its own and waits for it.
     *
     * @param patience how long it may take without receiving anything
     * @param stop     polled; true gives the work up
     * @param received told the bytes received, on the calling thread
     * @throws UpdateService.NoAnswerException nothing came for {@code patience}, or an earlier read is still stuck
     */
    <T> T read(@NotNull Duration patience, @NotNull BooleanSupplier stop, @NotNull LongConsumer received, @NotNull Work<T> work)
        throws IOException, InterruptedException {
        if (last != null && !last.isDone()) {
            throw new UpdateService.NoAnswerException();
        }
        Progress progress = new Progress();
        FutureTask<T> task = new FutureTask<>(() -> work.read(progress));
        last = task;
        Thread thread = new Thread(task, THREAD_NAME);
        thread.setDaemon(true);
        thread.start();
        try {
            while (true) {
                try {
                    return task.get(POLL_MS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    if (stop.getAsBoolean()) {
                        throw new IOException("Cancelled"); //$NON-NLS-1$
                    }
                    if (System.nanoTime() - progress.lastAt > patience.toNanos()) {
                        throw new UpdateService.NoAnswerException();
                    }
                    received.accept(progress.bytes);
                }
            }
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        } finally {
            if (!task.isDone()) {
                progress.givenUp = true;
                thread.join(ENDING_MS);
            }
        }
    }
}
