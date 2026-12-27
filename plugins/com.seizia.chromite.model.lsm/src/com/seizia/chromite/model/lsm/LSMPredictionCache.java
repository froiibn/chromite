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
package com.seizia.chromite.model.lsm;

import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.TokenStream;
import org.antlr.v4.runtime.atn.ATN;
import org.antlr.v4.runtime.atn.ParserATNSimulator;
import org.antlr.v4.runtime.atn.PredictionContextCache;
import org.antlr.v4.runtime.dfa.DFA;
import org.antlr.v4.runtime.dfa.DFAState;
import org.jkiss.code.NotNull;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 문법 하나의 파서들이 함께 쓰는 예측 결과. 다음 분석을 빠르게 하지만 읽은 문장의 모양마다 늘기만 하므로, 한도를 넘으면 버리고 새로 모은다.
 *
 * 설계: ANTLR이 생성한 파서는 이것을 정적 필드에 두어 앱이 끝날 때까지 놓지 않는다. {@code clearDFA()}는 상태만 비우고
 * {@link PredictionContextCache}는 계속 는다. 그래서 둘을 묶어 통째로 바꾼다. 돌고 있는 분석도 다음 예측부터 새것을 쓴다: 분석이 끝날 때까지
 * 옛것을 쥐면 긴 본문 여럿을 함께 읽을 때 힙이 찬다. ANTLR이 둘 다 스스로 잠그므로 여러 분석이 함께 써도 된다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성: 큰 스크립트 여러 개를 분석하면 힙이 찼다 (작업 913, docs/chromite/sql-parser-memory.md)
 */
public final class LSMPredictionCache {

    // About 280 MB of the 1 GB heap: 11 KB a state with its share of the contexts. A body of 200 lines of different statements
    // needs 15,000 to 23,500 by itself, and one that does not fit is learned again at every edit
    private static final int MAX_STATES = 25_000;

    private volatile Entries entries;

    /** The simulator for one parse. */
    @NotNull
    public ParserATNSimulator createSimulator(@NotNull Parser parser) {
        return new Simulator(parser, getEntries(parser.getATN()));
    }

    /** Two parses that find the limit passed at once may each start anew: the one that is not kept moves on at its next prediction. */
    @NotNull
    private Entries getEntries(@NotNull ATN atn) {
        Entries current = entries;
        if (current == null || current.states.get() > MAX_STATES) {
            current = Entries.create(atn);
            entries = current;
        }
        return current;
    }

    private record Entries(@NotNull DFA[] decisionToDFA, @NotNull PredictionContextCache contexts, @NotNull AtomicInteger states) {
        @NotNull
        static Entries create(@NotNull ATN atn) {
            // As the generated parser fills its own
            DFA[] decisionToDFA = new DFA[atn.getNumberOfDecisions()];
            for (int i = 0; i < decisionToDFA.length; i++) {
                decisionToDFA[i] = new DFA(atn.getDecisionState(i), i);
            }
            return new Entries(decisionToDFA, new PredictionContextCache(), new AtomicInteger());
        }
    }

    private class Simulator extends ParserATNSimulator {
        private final Entries own;

        Simulator(@NotNull Parser parser, @NotNull Entries own) {
            super(parser, parser.getATN(), own.decisionToDFA, own.contexts);
            this.own = own;
        }

        @Override
        public int adaptivePredict(@NotNull TokenStream input, int decision, @NotNull ParserRuleContext outerContext) {
            Entries latest = getEntries(atn);
            if (latest == own) {
                return super.adaptivePredict(input, decision, outerContext);
            }
            // The generated parser asks for its interpreter at every prediction, so nothing holds this one any more
            Simulator next = new Simulator(parser, latest);
            next.setPredictionMode(getPredictionMode());
            parser.setInterpreter(next);
            return next.adaptivePredict(input, decision, outerContext);
        }

        @Override
        protected DFAState addDFAState(DFA dfa, DFAState state) {
            DFAState kept = super.addDFAState(dfa, state);
            if (kept == state && kept != ERROR) {
                own.states.incrementAndGet();
            }
            return kept;
        }
    }
}
