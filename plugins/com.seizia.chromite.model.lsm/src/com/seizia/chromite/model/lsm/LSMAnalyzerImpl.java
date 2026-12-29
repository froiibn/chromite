/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.model.lsm;

import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ConsoleErrorListener;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.TokenSource;
import org.antlr.v4.runtime.atn.PredictionMode;
import org.antlr.v4.runtime.misc.ParseCancellationException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.stm.STMErrorListener;
import com.seizia.chromite.model.stm.STMParserOverrides;
import com.seizia.chromite.model.stm.STMSource;
import com.seizia.chromite.model.stm.STMTreeRuleNode;
import org.jkiss.utils.Pair;

import java.util.function.BooleanSupplier;

/**
 * 설계: 취소는 토큰 흐름({@link CancelableTokenStream})에서 확인한다. 생성된 파서는 예외로만 멈추고, 문법의 예측 한 번이 글 끝까지 읽을 수
 * 있어 규칙에 들어갈 때만 확인하면 긴 본문에서 늦게 멈춘다.
 *
 * 변경 이력:
 * - 2026-12-27 취소를 확인하는 {@code parseSqlQueryTree}: 긴 본문에서 입력을 계속하면 취소된 자동 완성 분석이 끝까지 돌며 쌓였다
 *   (작업 888, docs/chromite/swing-sql-completion.md "긴 본문의 응답 시간")
 * - 2026-12-29 {@code createTokenSource}: 파서에 줄 토큰을 어휘 분석기를 고치지 않고 바꿀 수 있게 함 (작업 1250)
 */
public abstract class LSMAnalyzerImpl<TLexer extends Lexer, TParser extends STMParserOverrides> implements LSMAnalyzer {

    private static final Log log = Log.getLog(LSMAnalyzerImpl.class);
    
    private final LSMAnalyzerParameters parameters;
    
    public LSMAnalyzerImpl(@NotNull LSMAnalyzerParameters parameters) {
        this.parameters = parameters;
    }

    @NotNull
    protected abstract Pair<TLexer, TParser> createParser(@NotNull STMSource source, @NotNull LSMAnalyzerParameters parameters);

    /**
     * The tokens as the parser gets them. The lexer itself also serves readers that do not parse.
     */
    @NotNull
    protected TokenSource createTokenSource(@NotNull TLexer lexer) {
        return lexer;
    }

    @NotNull
    protected abstract STMTreeRuleNode parseSqlQueryImpl(@NotNull TParser parser);

    @NotNull
    protected TParser prepareParser(
        @NotNull STMSource source,
        @Nullable STMErrorListener errorListener,
        @NotNull BooleanSupplier canceled
    ) {
        Pair<TLexer, TParser> pair = this.createParser(source, this.parameters);
        TLexer lexer = pair.getFirst();
        TParser parser = pair.getSecond();
        parser.setTokenStream(new CancelableTokenStream(createTokenSource(lexer), canceled));
        
        if (errorListener != null) {
            lexer.removeErrorListener(ConsoleErrorListener.INSTANCE);
            lexer.addErrorListener(errorListener);
            parser.removeErrorListener(ConsoleErrorListener.INSTANCE);
            parser.addErrorListener(errorListener);
        }
        
        parser.getInterpreter().setPredictionMode(PredictionMode.LL);
        
        return parser;
    }

    @Nullable
    @Override
    public STMTreeRuleNode parseSqlQueryTree(
        @NotNull STMSource source,
        @Nullable STMErrorListener errorListener,
        @NotNull BooleanSupplier canceled
    ) {
        try {
            TParser parser = prepareParser(source, errorListener, canceled);
            STMTreeRuleNode result = parseSqlQueryImpl(parser);
            result.fixup(parser);
            return result;
        } catch (RecognitionException e) {
            log.debug("Recognition exception occurred while trying to parse the query", e);
            return null;
        } catch (ParseCancellationException e) {
            return null;
        }
    }

    /**
     * Ends the parse with an exception, the only way out of the generated parser. Asks here and not at the rules: a single
     * prediction can read the text to its end.
     */
    private static class CancelableTokenStream extends CommonTokenStream {
        // Some tens of milliseconds of parsing
        private static final int CHECK_INTERVAL = 100;

        private final BooleanSupplier canceled;

        CancelableTokenStream(@NotNull TokenSource tokens, @NotNull BooleanSupplier canceled) {
            super(tokens);
            this.canceled = canceled;
        }

        @Override
        public void consume() {
            if (index() % CHECK_INTERVAL == 0 && canceled.getAsBoolean()) {
                throw new ParseCancellationException();
            }
            super.consume();
        }
    }
}
