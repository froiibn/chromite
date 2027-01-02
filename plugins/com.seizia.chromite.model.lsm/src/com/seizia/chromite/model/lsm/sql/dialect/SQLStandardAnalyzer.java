/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.lsm.sql.dialect;

import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.TokenSource;
import org.antlr.v4.runtime.TokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.jkiss.code.NotNull;
import com.seizia.chromite.model.lsm.LSMAnalyzerImpl;
import com.seizia.chromite.model.lsm.LSMAnalyzerParameters;
import com.seizia.chromite.model.lsm.LSMPredictionCache;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.stm.*;
import org.jkiss.utils.Pair;


/**
 * 설계: 문법은 모든 방언에 하나이므로 예측 결과({@link LSMPredictionCache})도 하나를 함께 쓴다. 한도가 연결마다가 아니라 앱 전체에 걸린다.
 *
 * 변경 이력:
 * - 2027-01-02 {@link KeywordNameTokenSource}에 T-SQL인지 알려 줌: 트리거의 머리가 다름 (작업 1417, docs/chromite/swing-sql-completion.md)
 * - 2026-12-29 이름으로 쓴 {@code END}와 {@code INSERT}를 파서에 이름으로 줌({@link KeywordNameTokenSource}). 읽지 못한 본문은
 *   블록 없이 다시 읽음({@link LooseBlockWords}) (작업 1250)
 * - 2026-12-27 생성된 파서의 정적 캐시 대신 한도가 있는 {@link LSMPredictionCache} (작업 913, docs/chromite/sql-parser-memory.md)
 */
public class SQLStandardAnalyzer extends LSMAnalyzerImpl<SQLStandardLexer, SQLStandardParser> {

    private static final LSMPredictionCache PREDICTION_CACHE = new LSMPredictionCache();

    private final boolean batchTriggers;

    public SQLStandardAnalyzer(LSMAnalyzerParameters parameters) {
        super(parameters);
        this.batchTriggers = parameters.proceduralSyntaxFamily() == SQLDialectFeatures.ProceduralSyntaxFamily.TSQL;
    }

    @NotNull
    @Override
    protected Pair<SQLStandardLexer, SQLStandardParser> createParser(@NotNull STMSource source, @NotNull LSMAnalyzerParameters parameters) {
        SQLStandardLexer lexer = createLexer(source, parameters);
        SQLStandardParser parser =  new SQLStandardParser(new CommonTokenStream(lexer), parameters);
        parser.setInterpreter(PREDICTION_CACHE.createSimulator(parser));
        return new Pair<>(lexer, parser);
    }
    
    public static SQLStandardLexer createLexer(@NotNull STMSource source, @NotNull LSMAnalyzerParameters parameters) {
        SQLStandardLexer lexer = new SQLStandardLexer(source.getStream(), parameters);
        return lexer;
    }

    @NotNull
    @Override
    protected TokenSource createTokenSource(@NotNull SQLStandardLexer lexer) {
        return new KeywordNameTokenSource(lexer, this.batchTriggers);
    }

    @NotNull
    @Override
    protected STMTreeRuleNode parseSqlQueryImpl(@NotNull SQLStandardParser parser) {
        STMTreeRuleNode root = parser.sqlQuery();
        CommonTokenStream tokens = (CommonTokenStream) parser.getInputStream();
        int readEnd = tokens.index();
        int knownEnd = tokens.size();
        boolean unreadTail = endsWithUnreadTail(root);
        if (unreadTail || isTextLeft(tokens)) {
            LooseBlockWords blockWords = new LooseBlockWords(tokens);
            if (!blockWords.isEmpty()) {
                // Only the reading of the text as it is tells its errors
                parser.removeErrorListeners();
                parser.reset();
                STMTreeRuleNode looseRoot = parser.sqlQuery();
                if (unreadTail ? !isTextLeft(tokens) && parser.getNumberOfSyntaxErrors() == 0 : tokens.index() > readEnd) {
                    root = looseRoot;
                    readEnd = tokens.index();
                    knownEnd = tokens.size();
                } else {
                    blockWords.unmark();
                }
            }
        }
        for (int i = readEnd; i < knownEnd && tokens.get(i).getType() != SQLStandardLexer.EOF; i++) {
            root.addErrorNode(new STMTreeTermErrorNode(tokens.get(i)));
        }
        return root;
    }

    private static boolean isTextLeft(@NotNull TokenStream tokens) {
        int next = 1;
        while (tokens.LA(next) == SQLStandardLexer.Semicolon) {
            next++;
        }
        return tokens.LA(next) != Token.EOF;
    }

    /**
     * The body of a routine that cannot be read is taken as the unknown rest of the statement.
     */
    private static boolean endsWithUnreadTail(@NotNull STMTreeRuleNode root) {
        ParseTree node = root;
        while (node.getChildCount() > 0 && !(node instanceof SQLStandardParser.DdlStatementTailContext)) {
            node = node.getChild(node.getChildCount() - 1);
        }
        return node instanceof SQLStandardParser.DdlStatementTailContext;
    }
}
