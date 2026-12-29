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

import org.antlr.v4.runtime.IntStream;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RuleContext;
import org.antlr.v4.runtime.TokenStream;
import org.antlr.v4.runtime.atn.ATN;
import org.antlr.v4.runtime.atn.ATNConfig;
import org.antlr.v4.runtime.atn.ATNConfigSet;
import org.antlr.v4.runtime.atn.ATNSimulator;
import org.antlr.v4.runtime.atn.ATNState;
import org.antlr.v4.runtime.atn.ParserATNSimulator;
import org.antlr.v4.runtime.atn.PredictionContextCache;
import org.antlr.v4.runtime.atn.PredictionMode;
import org.antlr.v4.runtime.atn.SemanticContext;
import org.antlr.v4.runtime.dfa.DFA;
import org.antlr.v4.runtime.dfa.DFAState;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 문법 하나의 파서들이 함께 쓰는 예측 결과. 다음 분석을 빠르게 하지만 읽은 문장의 모양마다 늘기만 하므로, 한도를 넘으면 버리고 새로 모은다.
 *
 * 설계: ANTLR이 생성한 파서는 이것을 정적 필드에 두어 앱이 끝날 때까지 놓지 않는다. {@code clearDFA()}는 상태만 비우고
 * {@link PredictionContextCache}는 계속 는다. 그래서 둘을 묶어 통째로 바꾼다. 돌고 있는 분석도 다음 예측부터 새것을 쓴다: 분석이 끝날 때까지
 * 옛것을 쥐면 긴 본문 여럿을 함께 읽을 때 힙이 찬다. ANTLR이 둘 다 스스로 잠그므로 여러 분석이 함께 써도 된다.
 *
 * ANTLR은 두 단계로 예측한다. 첫 단계(SLL)의 답은 DFA에 기억하지만, 거기서 갈래가 겹쳐 규칙 스택 전체로 다시 보는 둘째 단계(LL)의 답은
 * 기억하지 않는다. 이 문법은 UPDATE 하나에서만 열 번 가까이 둘째 단계로 가고 그때마다 문장 끝까지 읽으므로, 긴 본문은 한 글자를 고쳐도 처음처럼
 * 느렸다. 그래서 둘째 단계도 DFA처럼 기억한다({@link FullContextCache}). 나무는 달라지지 않는다. 둘째 단계의 답이 달려 있는 것은 넷뿐이고 모두
 * 견주기 때문이다:
 * - 결정과 규칙 스택: {@link FullContextKey}.
 * - 조건식의 답: ANTLR은 시작 상태를 만들 때만 조건식을 묻고 토큰을 읽어 가는 동안에는 묻지 않는다(지나간 것으로 친다). 조건식은 토큰의 글자나 파서의
 *   상태도 볼 수 있으므로 답을 예측마다 다시 물어 견준다. 우선순위 조건식(왼쪽 재귀 규칙)도 같은 자리에서 같은 방법으로 묻는다. 이 문법에는 없다.
 * - 읽은 토큰의 종류: 시작한 뒤에 ANTLR이 글에서 보는 것은 이것뿐이다.
 * 어느 갈래도 이어지지 않는 글은 기억하지 않고 ANTLR에 맡긴다: 오류의 자리와 글이 그대로다. 겹침을 알리는 리스너 호출은 하지 않는다(듣는 곳이 없다).
 *
 * 첫 단계의 상태는 ANTLR이 견주지 않는 것 하나를 더 견준다({@link MarkedState}). 그러지 않으면 같은 글이 앞서 읽은 글에 따라 다르게 읽힌다.
 *
 * 둘째 단계는 한도를 따로 두고 약하게 쥔다. 한도를 넘거나, 힙이 모자라거나, 한동안 쓰지 않으면 이것만 버려지고, 다음 분석 한 번이 기억하지 않을 때만큼
 * 걸린다.
 *
 * 변경 이력:
 * - 2026-12-29 {@code SELECT $1}을 읽은 뒤에는 {@code SELECT a OR (b FROM t}가 오류로 읽혔다. 문장의 종류를 아는 검사도 이 나무를 본다 (작업 934)
 * - 2026-12-28 긴 프로시저 본문을 고칠 때마다 몇 초씩 걸려 둘째 단계의 답도 기억한다 (작업 889)
 * - 2026-12-27 최초 작성: 큰 스크립트 여러 개를 분석하면 힙이 찼다 (작업 913, docs/chromite/sql-parser-memory.md)
 */
public final class LSMPredictionCache {

    // About 280 MB of the 1 GB heap: 11 KB a state with its share of the contexts. A body of 200 lines of different statements
    // needs 15,000 to 23,500 by itself, and one that does not fit is learned again at every edit
    private static final int MAX_STATES = 25_000;

    // About 70 MB: 3.5 KB a state. The body of 200 lines of different statements needs 16,000
    private static final int MAX_FULL_CONTEXT_STATES = 20_000;

    private volatile Entries entries;
    private volatile SoftReference<FullContextCache> fullContextCache = new SoftReference<>(null);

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

    /** As {@link #getEntries}, but a prediction under way goes on with the cache it has: it is one prediction and not the whole parse. */
    @NotNull
    private FullContextCache getFullContextCache(@NotNull ATN atn) {
        FullContextCache current = fullContextCache.get();
        if (current == null || current.states.get() > MAX_FULL_CONTEXT_STATES) {
            current = FullContextCache.create(atn);
            fullContextCache = new SoftReference<>(current);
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

    /**
     * A state of the first stage that also tells which configurations have left the rule the prediction started in. Where no
     * alternative goes on, ANTLR takes one that has: that mark decides between a tree and an error. But it leaves the mark out
     * when it compares states, so the text that reached a state first would decide for all later ones.
     */
    private static final class MarkedState extends DFAState {
        // Null where it can't matter: a prediction doesn't go on from an accept state
        @Nullable
        private final BitSet left;

        MarkedState(@NotNull DFAState state) {
            super(state.configs);
            isAcceptState = state.isAcceptState;
            prediction = state.prediction;
            requiresFullContext = state.requiresFullContext;
            predicates = state.predicates;
            BitSet marks = null;
            for (int i = 0; !isAcceptState && i < configs.size(); i++) {
                if (configs.get(i).getOuterContextDepth() > 0) {
                    marks = marks == null ? new BitSet(configs.size()) : marks;
                    marks.set(i);
                }
            }
            left = marks;
        }

        @Override
        public int hashCode() {
            return super.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof MarkedState state && Objects.equals(left, state.left) && super.equals(state);
        }
    }

    /**
     * What the second stage has learned.
     *
     * @param contexts makes equal rule stacks one. Apart from those of the DFA, which would keep them after this cache is gone
     * @param configs  makes equal configurations one: a state has a hundred and more, and most are in several states
     */
    private record FullContextCache(
        @NotNull Map<FullContextKey, List<FullContextStart>> starts,
        @NotNull ATNSimulator contexts,
        @NotNull Map<ATNConfig, ATNConfig> configs,
        @NotNull AtomicInteger states
    ) {
        @NotNull
        static FullContextCache create(@NotNull ATN atn) {
            return new FullContextCache(
                new ConcurrentHashMap<>(),
                new ParserATNSimulator(atn, new DFA[0], new PredictionContextCache()),
                new ConcurrentHashMap<>(),
                new AtomicInteger()
            );
        }

        /** As ANTLR keeps those of a DFA state. It changes a configuration only while it fills the set the configuration was made for. */
        @NotNull
        FullContextState keep(@NotNull ATNConfigSet set) {
            set.optimizeConfigs(contexts);
            set.setReadonly(true);
            set.configs.replaceAll(config -> {
                ATNConfig known = configs.putIfAbsent(config, config);
                return known == null ? config : known;
            });
            states.incrementAndGet();
            return FullContextState.of(set);
        }
    }

    /** A decision with the rules around it: the states that called them, from the innermost. */
    private record FullContextKey(int decision, @NotNull List<Integer> invokingStates) {
        @NotNull
        static FullContextKey of(int decision, @NotNull ParserRuleContext context) {
            List<Integer> invokingStates = new ArrayList<>();
            for (RuleContext current = context; current != null; current = current.parent) {
                invokingStates.add(current.invokingState);
            }
            return new FullContextKey(decision, invokingStates);
        }
    }

    /** A predicate of the grammar and what it answered where the prediction started. */
    private record PredicateResult(@NotNull SemanticContext predicate, boolean result) {
    }

    /**
     * Where a prediction starts. ANTLR leaves out the ways whose predicate fails, so there is one start for each set of answers. States
     * with equal configurations are one, as in a DFA: what is kept grows with the variety of the statements and not with their number.
     */
    private record FullContextStart(
        @NotNull List<PredicateResult> predicates,
        @NotNull FullContextState state,
        @NotNull Map<ATNConfigSet, FullContextState> states
    ) {
    }

    /** Has either the configurations to go on from or, at the end of the prediction, the alternative. */
    private record FullContextState(@Nullable ATNConfigSet configs, int alternative, @NotNull Map<Integer, FullContextState> next) {
        @NotNull
        static FullContextState of(@NotNull ATNConfigSet configs) {
            return new FullContextState(configs, ATN.INVALID_ALT_NUMBER, new ConcurrentHashMap<>(2));
        }

        @NotNull
        static FullContextState end(int alternative) {
            return new FullContextState(null, alternative, Map.of());
        }
    }

    private class Simulator extends ParserATNSimulator {
        private final Entries own;
        // Set while a start is computed
        private List<PredicateResult> predicates;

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

        /** ANTLR computes the full-context start before it calls {@link #execATNWithFullContext}, which finds it here most of the time. */
        @Override
        protected ATNConfigSet computeStartState(ATNState state, RuleContext context, boolean fullContext) {
            return fullContext ? null : super.computeStartState(state, context, false);
        }

        @Override
        protected boolean evalSemanticContext(SemanticContext predicate, ParserRuleContext context, int alternative, boolean fullContext) {
            boolean result = super.evalSemanticContext(predicate, context, alternative, fullContext);
            if (predicates != null) {
                predicates.add(new PredicateResult(predicate, result));
            }
            return result;
        }

        /** Decides as ANTLR does in {@link PredictionMode#LL}, the only mode in use, but goes over remembered states. */
        @Override
        protected int execATNWithFullContext(
            DFA dfa, DFAState conflict, ATNConfigSet ignored, TokenStream input, int startIndex, ParserRuleContext outerContext
        ) {
            input.seek(startIndex);
            FullContextCache cache = getFullContextCache(atn);
            FullContextStart start = getFullContextStart(cache, dfa, outerContext);
            input.seek(startIndex);
            FullContextState current = start.state;
            int token = input.LA(1);
            while (true) {
                FullContextState next = current.next.get(token);
                if (next == null) {
                    next = computeNext(cache, start, current, token);
                    if (next == null) {
                        // No alternative goes on: ANTLR's own way takes one that ended before, or reports the error
                        ATNConfigSet configs = super.computeStartState(dfa.atnStartState, outerContext, true);
                        return super.execATNWithFullContext(dfa, conflict, configs, input, startIndex, outerContext);
                    }
                    current.next.put(token, next);
                }
                if (next.alternative != ATN.INVALID_ALT_NUMBER) {
                    return next.alternative;
                }
                current = next;
                if (token != IntStream.EOF) {
                    input.consume();
                    token = input.LA(1);
                }
            }
        }

        @NotNull
        private FullContextStart getFullContextStart(
            @NotNull FullContextCache cache, @NotNull DFA dfa, @NotNull ParserRuleContext outerContext
        ) {
            List<FullContextStart> starts = cache.starts.computeIfAbsent(
                FullContextKey.of(dfa.decision, outerContext), key -> new CopyOnWriteArrayList<>());
            for (FullContextStart start : starts) {
                if (isSamePredicates(start, outerContext)) {
                    return start;
                }
            }
            predicates = new ArrayList<>();
            try {
                ATNConfigSet configs = super.computeStartState(dfa.atnStartState, outerContext, true);
                FullContextStart start = new FullContextStart(predicates, cache.keep(configs), new ConcurrentHashMap<>());
                starts.add(start);
                return start;
            } finally {
                predicates = null;
            }
        }

        private boolean isSamePredicates(@NotNull FullContextStart start, @NotNull ParserRuleContext outerContext) {
            for (PredicateResult known : start.predicates) {
                if (known.predicate.eval(parser, outerContext) != known.result) {
                    return false;
                }
            }
            return true;
        }

        @Nullable
        private FullContextState computeNext(
            @NotNull FullContextCache cache, @NotNull FullContextStart start, @NotNull FullContextState current, int token
        ) {
            ATNConfigSet reach = computeReachSet(current.configs, token, true);
            if (reach == null) {
                return null;
            }
            int alternative = getUniqueAlt(reach);
            if (alternative == ATN.INVALID_ALT_NUMBER) {
                alternative = PredictionMode.resolvesToJustOneViableAlt(PredictionMode.getConflictingAltSubsets(reach));
            }
            if (alternative != ATN.INVALID_ALT_NUMBER) {
                return FullContextState.end(alternative);
            }
            FullContextState known = start.states.get(reach);
            if (known != null) {
                return known;
            }
            FullContextState state = cache.keep(reach);
            known = start.states.putIfAbsent(reach, state);
            return known == null ? state : known;
        }

        /** ANTLR changes no state after it adds it, and looks up and adds under one lock. */
        @Override
        protected DFAState addDFAState(DFA dfa, DFAState state) {
            if (state == ERROR) {
                return state;
            }
            DFAState marked = new MarkedState(state);
            DFAState kept = super.addDFAState(dfa, marked);
            if (kept == marked) {
                own.states.incrementAndGet();
            }
            return kept;
        }
    }
}
