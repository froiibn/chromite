/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
parser grammar SQLStandardParser;

options {
    tokenVocab=SQLStandardLexer;
    superClass=com.seizia.chromite.model.stm.STMParserOverrides;
    contextSuperClass=com.seizia.chromite.model.stm.STMTreeRuleNode;
}

@header {
    /*
     * DBeaver - Universal Database Manager
     * Copyright (C) 2010-2026 DBeaver Corp and others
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
    package com.seizia.chromite.model.lsm.sql.impl.syntax;

    import java.util.*;

    import com.seizia.chromite.model.lsm.*;
}

@parser::members {
    private final Set<Integer> nonCorrelationNameTokens = Set.of(
        SQLStandardLexer.CROSS,
        SQLStandardLexer.JOIN,
        SQLStandardLexer.INNER,
        SQLStandardLexer.OUTER,
        SQLStandardLexer.UNION,
        SQLStandardLexer.LEFT,
        SQLStandardLexer.RIGHT,
        SQLStandardLexer.FULL,
        SQLStandardLexer.NATURAL,
        SQLStandardLexer.STRAIGHT_JOIN,
        SQLStandardLexer.APPLY_JOIN
    );

    private boolean isAnonymousParametersEnabled;
    private boolean isNamedParametersEnabled;
    private Set<String> typeModifierKeywords = Collections.emptySet();
    private Set<String> signatureModifierKeywords = Collections.emptySet();
    private Set<String> knownTypeNames = Collections.emptySet();
    private int maxKnownTypeWords = 1;
    private com.seizia.chromite.model.sql.SQLDialectFeatures.TrailingSelectIntoSupport trailingSelectIntoSupport =
        com.seizia.chromite.model.sql.SQLDialectFeatures.TrailingSelectIntoSupport.NONE;
    private boolean trailingSelectIntoAllowed() {
        for (RuleContext current = this.getContext(); current != null; current = current.getParent()) {
            if (current.getRuleIndex() == RULE_proceduralStatement) {
                return this.trailingSelectIntoSupport != com.seizia.chromite.model.sql.SQLDialectFeatures.TrailingSelectIntoSupport.NONE;
            }
        }
        // MySQL also permits session-variable targets outside stored programs.
        return this.trailingSelectIntoSupport == com.seizia.chromite.model.sql.SQLDialectFeatures.TrailingSelectIntoSupport.ANY &&
            this.getInputStream().LA(2) == SQLStandardLexer.BatchVariableName;
    }
    private boolean isUnquotedWord(int offset) {
        Token token = this.getInputStream().LT(offset);
        return token.getType() != Token.EOF && token.getType() != SQLStandardLexer.DelimitedIdentifier &&
            token.getType() != SQLStandardLexer.Quotted && token.getType() != SQLStandardLexer.Period &&
            token.getType() != SQLStandardLexer.Comma && token.getType() != SQLStandardLexer.LeftParen &&
            token.getType() != SQLStandardLexer.RightParen && token.getType() != SQLStandardLexer.Semicolon &&
            token.getType() != SQLStandardLexer.EqualsOperator;
    }
    private boolean typeModifierAt(int offset) {
        return isUnquotedWord(offset) && this.typeModifierKeywords.contains(
            this.getInputStream().LT(offset).getText().toUpperCase(Locale.ROOT));
    }
    private boolean signatureModifierAt(int offset) {
        return isUnquotedWord(offset) && this.signatureModifierKeywords.contains(
            this.getInputStream().LT(offset).getText().toUpperCase(Locale.ROOT));
    }
    private boolean namedRoutineArgumentAhead() {
        int offset = 1;
        while (signatureModifierAt(offset)) {
            offset++;
        }
        TokenStream tokens = this.getInputStream();
        if (tokens.LA(offset) == Token.EOF || tokens.LA(offset + 1) == Token.EOF ||
            tokens.LA(offset + 1) == SQLStandardLexer.Comma || tokens.LA(offset + 1) == SQLStandardLexer.RightParen ||
            tokens.LA(offset + 1) == SQLStandardLexer.LeftParen || tokens.LA(offset + 1) == SQLStandardLexer.Period) {
            return false;
        }
        // A known multiword type takes precedence over interpreting its second word as a parameter type.
        if (isUnquotedWord(offset)) {
            StringBuilder phrase = new StringBuilder();
            for (int i = offset; isUnquotedWord(i) && i < offset + this.maxKnownTypeWords; i++) {
                if (i > offset) {
                    phrase.append(' ');
                }
                phrase.append(tokens.LT(i).getText().toUpperCase(Locale.ROOT));
                if (i > offset && this.knownTypeNames.contains(phrase.toString())) {
                    return false;
                }
            }
            if (this.knownTypeNames.contains(tokens.LT(offset).getText().toUpperCase(Locale.ROOT)) &&
                typeModifierAt(offset + 1)) {
                return false;
            }
        }
        if (signatureModifierAt(offset + 1)) {
            int typeOffset = offset + 1;
            do {
                typeOffset++;
            } while (signatureModifierAt(typeOffset));
            // A mode after the name is only meaningful when an actual type can follow it.
            return isUnquotedWord(typeOffset) || tokens.LA(typeOffset) == SQLStandardLexer.DelimitedIdentifier ||
                tokens.LA(typeOffset) == SQLStandardLexer.Quotted;
        }
        return true;
    }
    private boolean modifierAhead(boolean signature) {
        return signature ? signatureModifierAt(1) : typeModifierAt(1);
    }
    private boolean returnClauseAhead() {
        int token = this.getInputStream().LA(1);
        return token == SQLStandardLexer.RETURN || token == SQLStandardLexer.RETURNS;
    }
    private com.seizia.chromite.model.sql.SQLDialectFeatures.ProceduralSyntaxFamily proceduralSyntaxFamily =
        com.seizia.chromite.model.sql.SQLDialectFeatures.ProceduralSyntaxFamily.GENERIC;

    public SQLStandardParser(TokenStream input, LSMAnalyzerParameters parameters) {
        this(input);
        this.isAnonymousParametersEnabled = parameters.isAnonymousSqlParametersEnabled();
        this.isNamedParametersEnabled = parameters.isSqlParametersEnabled();
        this.proceduralSyntaxFamily = parameters.proceduralSyntaxFamily();
        this.trailingSelectIntoSupport = parameters.trailingSelectIntoSupport();
        this.typeModifierKeywords = parameters.typeModifierKeywords();
        this.signatureModifierKeywords = parameters.signatureModifierKeywords();
        this.knownTypeNames = parameters.knownTypeNames();
        this.maxKnownTypeWords = this.knownTypeNames.stream().mapToInt(name -> name.split(" ").length).max().orElse(1);
    }

    private boolean isGenericProceduralSyntax() {
        return this.proceduralSyntaxFamily == com.seizia.chromite.model.sql.SQLDialectFeatures.ProceduralSyntaxFamily.GENERIC;
    }

    private boolean isTsqlProceduralSyntax() {
        return this.proceduralSyntaxFamily == com.seizia.chromite.model.sql.SQLDialectFeatures.ProceduralSyntaxFamily.TSQL;
    }

    private boolean isFirebirdProceduralSyntax() {
        return this.proceduralSyntaxFamily == com.seizia.chromite.model.sql.SQLDialectFeatures.ProceduralSyntaxFamily.FIREBIRD_PSQL;
    }

    private boolean validCorrelationNameFollows() {
        int nextToken = this.getInputStream().LA(1);
        return nextToken == SQLStandardLexer.AS || !this.nonCorrelationNameTokens.contains(nextToken);
    };

    // The opening delimiter is kept by the parser, so nested SQL retains its original source positions.
    private boolean atDollarQuoteDelimiter(String opening) {
        TokenStream tokens = this.getInputStream();
        if (tokens.LA(1) == SQLStandardLexer.DoubleDollar) {
            return opening.equals("$$");
        }
        if (tokens.LA(1) == SQLStandardLexer.Dollar) {
            StringBuilder delimiter = new StringBuilder("$");
            int i = 2;
            if (tokens.LA(i) != SQLStandardLexer.Dollar && tokens.LA(i) != Token.EOF) {
                delimiter.append(tokens.LT(i++).getText());
            }
            if (tokens.LA(i) == SQLStandardLexer.Dollar) {
                return opening.equals(delimiter.append('$').toString());
            }
        }
        return false;
    }

    // DECLARE begins both script-variable statements and SQL/PSM cursor or table declarations.
    private boolean isProceduralDeclarationAhead() {
        TokenStream tokens = this.getInputStream();
        if (tokens.LA(1) != SQLStandardLexer.DECLARE) {
            return false;
        }
        if (tokens.LA(2) == SQLStandardLexer.GLOBAL || tokens.LA(2) == SQLStandardLexer.LOCAL) {
            return true;
        }
        for (int i = 2; i < 12; i++) {
            int next = tokens.LA(i);
            if (next == SQLStandardLexer.CURSOR || next == SQLStandardLexer.TABLE) {
                return true;
            }
            if (next == SQLStandardLexer.Semicolon || next == SQLStandardLexer.DEFAULT ||
                next == SQLStandardLexer.EqualsOperator || next == Token.EOF) {
                return false;
            }
        }
        return false;
    }
}

// root rule for script
sqlQueries: sqlQuery (Semicolon sqlQuery)* Semicolon? EOF; // EOF - don't stop early. must match all input
sqlQuery: (variableStatement+ sqlQueryBody?|sqlQueryBody) anyWord??;
sqlQueryBody: directSqlDataStatement|anonymousBlockStatement|localRelationDeclaration|cursorDeclaration|cursorOperation|
    callStatement|sqlSchemaStatement|sqlTransactionStatement|sqlSessionStatement|selectStatementSingleRow;
variableStatement: {!isProceduralDeclarationAhead()}? variableDeclarationStatement|variableAssignmentStatement;
variableDeclarationStatement: DECLARE (OR REPLACE)? VARIABLE? variableDeclaration (Comma variableDeclaration)*;
variableDeclaration: variableName dataType? variableInitializer?;
variableAssignmentStatement: SET (VAR|VARIABLE)? variableAssignment (Comma variableAssignment)*;
variableAssignment: variableName EqualsOperator valueExpression;
variableName: variableExpression|identifier;
variableInitializer: (EqualsOperator|DEFAULT) valueExpression;

directSqlDataStatement: withClause? (deleteStatement|selectStatement|insertStatement|updateStatement|mergeStatement);
selectStatement: queryExpression ({trailingSelectIntoAllowed()}? selectIntoClause)?;

// data type literals
sign: PlusSign|MinusSign;
literal: (signedNumericLiteral|generalLiteral);
unsignedNumericLiteral: (UnsignedInteger|DecimalLiteral|ApproximateNumericLiteral);
signedNumericLiteral: sign? unsignedNumericLiteral;
characterStringLiteral: ((Introducer characterSetSpecification)? StringLiteralContent)|NationalCharacterStringLiteral|BitStringLiteral|HexStringLiteral;
generalLiteral: characterStringLiteral|datetimeLiteral|intervalLiteral;
datetimeLiteral: dateLiteral|timeLiteral|timestampLiteral;
dateLiteral: DATE StringLiteralContent;
timeLiteral: TIME StringLiteralContent;
timestampLiteral: TIMESTAMP StringLiteralContent;
// intervalLiteral: INTERVAL sign? StringLiteralContent intervalQualifier;
intervalLiteral: INTERVAL sign? valueExpressionPrimary intervalQualifier?;

// identifiers
characterSetSpecification: qualifiedName;
characterSetName: qualifiedName;
schemaName: qualifiedName;

qualifiedName: identifier (Period identifier)* Period??;
identifier: (Introducer characterSetSpecification)? actualIdentifier;
actualIdentifier: (Identifier|DelimitedIdentifier|nonReserved|Quotted|BatchVariableName);

// data types
dataType: (arrayType|datetimeType|intervalType|(qualifiedName|CHARACTER) typeModifier* typeArguments? (CHARACTER SET characterSetSpecification)?);
arrayType: ARRAY LeftParen dataType RightParen; // TODO parse it conditionally on the database engine?
datetimeType: DATE|TIME typeArguments? (timeZoneQualifier TIME ZONE)?|TIMESTAMP typeArguments? (timeZoneQualifier TIME ZONE)?;
intervalType: INTERVAL intervalQualifier;
intervalQualifier: (startField TO endField|singleDatetimeField);
startField: nonSecondDatetimeField (LeftParen intervalLeadingFieldPrecision RightParen)?;
nonSecondDatetimeField: (YEAR|MONTH|DAY|HOUR|MINUTE);
intervalLeadingFieldPrecision: UnsignedInteger;
endField: (nonSecondDatetimeField|SECOND (LeftParen intervalFractionalSecondsPrecision RightParen)?);
intervalFractionalSecondsPrecision: UnsignedInteger;
singleDatetimeField: (nonSecondDatetimeField (LeftParen intervalLeadingFieldPrecision RightParen)?|SECOND (LeftParen intervalLeadingFieldPrecision (Comma intervalFractionalSecondsPrecision)? RightParen)?);

// column definition
columnDefinition: columnName dataType typeModifier* defaultClause? columnConstraintDefinition* anyWordWithAnyValue?;
columnName: identifier;

// default
defaultClause: DEFAULT valueExpression;

// column constraints
columnConstraintDefinition: (constraintNameDefinition)? columnConstraint (constraintAttributes)?;
constraintNameDefinition: CONSTRAINT constraintName;
constraintName: qualifiedName;
columnConstraint: columnConstraintNotNull|columnConstraintUnique|columnConstraintPrimaryKey|referencesSpecification|checkConstraintDefinition;
columnConstraintNotNull: NOT NULL;
columnConstraintUnique: UNIQUE;
columnConstraintPrimaryKey: PRIMARY KEY;
checkConstraintDefinition: CHECK LeftParen searchCondition? RightParen;

// references
referencesSpecification: REFERENCES referencedTableAndColumns (MATCH matchType)? referentialTriggeredAction?;
referencedTableAndColumns: tableName (LeftParen referenceColumnList RightParen)?;
tableName: qualifiedName;
referenceColumnList: columnNameList;
columnNameList: (columnName|anyUnexpected??) (Comma (columnName|anyUnexpected??))* Comma*;
matchType: FULL|PARTIAL;
referentialTriggeredAction: updateRule deleteRule? | deleteRule updateRule?;
updateRule: ON UPDATE referentialAction;
referentialAction: CASCADE|SET NULL|SET DEFAULT|NO ACTION;
deleteRule: ON DELETE referentialAction;

// search conditions
searchCondition: booleanTerm (OR (booleanTerm|unfinishedPart))* anyUnexpected??;
booleanTerm: booleanFactor (AND (booleanFactor|unfinishedPart))*;
booleanFactor: NOT (booleanTest|unfinishedPart) | booleanTest;
booleanTest: booleanPrimary (IS (NOT)? truthValue)?;
booleanPrimary: (predicate|LeftParen searchCondition RightParen|truthValue);
predicate: (existsPredicate|likePredicate|rowValuePredicate);

rowValuePredicate: rowValueConstructor (comparisonPredicate|betweenPredicate|inPredicate|nullPredicate|quantifiedComparisonPredicate|matchPredicate|overlapsPredicate)?;
comparisonPredicate: compOp rowValueConstructor?;
betweenPredicate: (NOT)? BETWEEN (rowValueConstructor (AND rowValueConstructor?)?)?;
inPredicate: (NOT)? IN inPredicateValue?;
nullPredicate: IS (NOT? NULL | NOTNULL)?;
quantifiedComparisonPredicate: compOp quantifier tableSubquery?;
matchPredicate: MATCH (UNIQUE)? (matchType)? tableSubquery?;
overlapsPredicate: OVERLAPS rowValueConstructor?;

compOp: (EqualsOperator|NotEqualsOperator|LessThanOperator|GreaterThanOperator|LessThanOrEqualsOperator|GreaterThanOrEqualsOperator|Tilda|REGEXP);
quantifier: (ALL|SOME|ANY);
truthValue: (TRUE|FALSE|UNKNOWN);
existsPredicate: EXISTS tableSubquery;
likePredicate: matchValue (NOT)? (LIKE|ILIKE) pattern? (ESCAPE escapeCharacter)?;
matchValue: characterValueExpression;
pattern: characterValueExpression;
escapeCharacter: characterValueExpression;
inPredicateValue: (tableSubquery|(LeftParen valueExpression? (Comma valueExpression?)* RightParen));

rowValueConstructor: (rowValueConstructorElement|LeftParen rowValueConstructorList unexpectedValueTail?? RightParen|rowSubquery);
rowValueConstructorElement: (valueExpression|defaultSpecification);
nullSpecification: NULL;
defaultSpecification: DEFAULT;
rowValueConstructorList: rowValueConstructorElement (Comma rowValueConstructorElement?)*;
rowSubquery: subquery;
generalValueSpecification: (parameterSpecification|dynamicParameterSpecification|USER|CURRENT_USER|SESSION_USER|SYSTEM_USER|VALUE);
parameterSpecification: parameterName (indicatorParameter)?;
parameterName: Colon identifier;
indicatorParameter: (INDICATOR)? parameterName;
dynamicParameterSpecification: QuestionMark;
columnReference: qualifiedName tupleRefSuffix?;
tupleRefSuffix: Period Asterisk;
valueReference: valueRefNestedExpr valueRefIndexingStep* (valueRefMemberStep valueRefIndexingStep*)*
              | columnReference (valueRefIndexingStep+ (valueRefMemberStep valueRefIndexingStep*)*)?;
valueRefNestedExpr: LeftParen valueReference RightParen;
valueRefIndexingStep: LeftBracket (valueRefIndexingStepDirect|valueRefIndexingStepSlice) RightBracket;
valueRefIndexingStepDirect: signedNumericLiteral;
valueRefIndexingStepSlice: signedNumericLiteral? Colon signedNumericLiteral?;
valueRefMemberStep: Period identifier?;
correlationName: identifier;

withClause: (WITH|SUBQUERY_WITH) RECURSIVE? cteList;
cteList: with_list_element (Comma with_list_element)*;
with_list_element: queryName (LeftParen columnNameList RightParen)? AS anyWordsWithProperty? subquery;
queryName: identifier;

// select, subquery
scalarSubquery: subquery;
subquery: LeftParen queryExpression RightParen;
unionTerm: UNION (ALL)? (correspondingSpec)? queryTerm;
exceptTerm: EXCEPT (ALL)? (correspondingSpec)? queryTerm;
nonJoinQueryExpression: nonJoinQueryTerm|queryExpression;
nonJoinQueryTerm: queryPrimary intersectTerm*;
intersectTerm: (INTERSECT (ALL)? (correspondingSpec)? queryPrimary);
nonJoinQueryPrimary: (simpleTable|LeftParen nonJoinQueryExpression RightParen);
simpleTable: (querySpecification|tableValueConstructor|explicitTable);
querySpecification: SELECT (setQuantifier)? (topExpression)? selectList (tableExpression|selectCondition)?;
setQuantifier: DISTINCT | ALL | UNIQUE;
selectList: selectSublist (Comma selectSublist)*; // (Comma selectSublist)* contains any quantifier for error recovery;
selectSublist: (Asterisk|derivedColumn)? anyUnexpected??;
derivedColumn: valueExpression (asClause)?;
asClause: (AS)? columnName;
tableExpression: fromClause whereClause? groupByClause? havingClause? orderByClause? limitClause?;
queryPrimary: (nonJoinQueryPrimary|joinedTable);
queryTerm: (nonJoinQueryTerm|joinedTable);
queryExpression: (joinedTable|nonJoinQueryTerm) (unionTerm|exceptTerm)*|subqueryWithQuery;

// from
fromClause: FROM tableReference (Comma fromClauseTerm)*;
fromClauseTerm:  LATERAL? tableReference;
nonjoinedTableReference: (functionCallExpression|(tableName (PARTITION anyProperty)?)|derivedTable) correlationSpecification? tableReferenceHints??;
// The join comes first: in a block, a table and unknown text that starts with JOIN would match as well
tableReference: (joinedTable|nonjoinedTableReference)|anyUnexpected??;
tableReferenceHints: (tableHintKeywords|anyWord)+ anyProperty; // dialect-specific options, should be described and moved to dialects in future
joinedTable: (nonjoinedTableReference|(LeftParen joinedTable RightParen)) (naturalJoinTerm|crossJoinTerm)+;
correlationSpecification: { validCorrelationNameFollows() }? (AS)? correlationName (LeftParen derivedColumnList RightParen)?;
derivedColumnList: columnNameList;
derivedTable: tableSubquery;
tableSubquery: subquery;

//joins
// Only one table behind APPLY: the next join starts from all tables before it, so that their columns stay visible
crossJoinTerm: CROSS JOIN LATERAL? tableReference | applyWords (nonjoinedTableReference|(LeftParen joinedTable RightParen)|anyUnexpected??);
naturalJoinTerm: ((NATURAL? joinType? JOIN LATERAL?)|(STRAIGHT_JOIN)) tableReference (joinSpecification|anyUnexpected??)?;
joinType: (INNER|outerJoinType (OUTER)?|UNION);
outerJoinType: (LEFT|RIGHT|FULL);
joinSpecification: (joinCondition|namedColumnsJoin);
joinCondition: ON searchCondition?;
namedColumnsJoin: USING LeftParen joinColumnList RightParen;
joinColumnList: columnNameList;

// conditions
whereClause: WHERE searchCondition?;
groupByClause: GROUP BY groupingColumnReferenceList?;
groupingColumnReferenceList: groupingColumnReference (Comma (groupingColumnReference|unfinishedPart))*;
groupingColumnReference: columnIndex | valueReference | subqueryKey | anyWordsWithProperty;
havingClause: HAVING searchCondition?;
tableValueConstructor: VALUES ((rowValueConstructor|unfinishedRow) (Comma (rowValueConstructor|unfinishedRow))*);
explicitTable: TABLE tableName?;
correspondingSpec: CORRESPONDING (BY LeftParen correspondingColumnList RightParen)?;
correspondingColumnList: columnNameList;
caseExpression: (caseAbbreviation|simpleCase|searchedCase);
caseAbbreviation: (NULLIF LeftParen valueExpression Comma valueExpression RightParen|COALESCE LeftParen valueExpression (Comma valueExpression)+ RightParen);
simpleCase: CASE (valueExpression|searchCondition)? simpleWhenClause+ (elseClause)? END;
simpleWhenClause: WHEN (valueExpression|searchCondition)? (THEN result?|unfinishedPart);
result: valueExpression|searchCondition;
elseClause: ELSE result?;
searchedCase: CASE (searchedWhenClause)* (elseClause)? END;
searchedWhenClause: WHEN searchCondition? THEN result?;
castSpecification: CAST LeftParen (castOperand AS|unfinishedCast) dataType typeModifier* RightParen;
castOperand: valueExpression;

overClause: OVER LeftParen (PARTITION BY valueExpression (Comma valueExpression)*)? orderByClause? ((ROWS|RANGE) anyUnexpected)? RightParen;

// functions and operators
//valueExpression: (numericValueExpression|characterValueExpression|datetimeValueExpression|intervalValueExpression);

valueExpression: valueExpressionPrimaryBased|extractExpressionBased|anyWordsWithPropertyBased
                  |valueExpressionPrimarySignedBased|extractExpressionSignedBased|anyWordsWithPropertySignedBased
                  |intervalExpressionBased|(sign? valueExpressionPrimary);

valueExpressionPrimarySignedBased: sign valueExpressionPrimary (                       numericOperation|intervalOperation|intervalOperation2);
      valueExpressionPrimaryBased:      valueExpressionPrimary (concatenationOperation|numericOperation|intervalOperation|intervalOperation2);
     extractExpressionSignedBased: sign extractExpression      (                       numericOperation|                  intervalOperation2);
           extractExpressionBased:      extractExpression      (                       numericOperation|                  intervalOperation2);
  anyWordsWithPropertySignedBased: sign anyWordsWithProperty   (                       numericOperation|                  intervalOperation2);
        anyWordsWithPropertyBased:      anyWordsWithProperty   (concatenationOperation|numericOperation|                  intervalOperation2);
          intervalExpressionBased: (LeftParen datetimeValueExpression MinusSign anyWordsWithProperty RightParen intervalQualifier) (sign intervalTerm)*;

concatenationOperation: (ConcatenationOperator characterPrimary)+;
numericOperation:                           (((Asterisk|Solidus) factor)+ (sign term)*)|((sign term)+);

intervalOperation:       intervalQualifier?((((Asterisk|Solidus) factor)+ (sign intervalTerm)*)|((sign intervalTerm)+));
intervalOperation2: Asterisk intervalFactor((((Asterisk|Solidus) factor)+ (sign intervalTerm)*)|((sign intervalTerm)+));

valueExpressionPrimary: valueExpressionAtom valueExpressionAttributeSpec? valueExpressionCastSpec?;
valueExpressionAttributeSpec: Colon Identifier; // https://docs.snowflake.com/en/user-guide/tutorials/json-basics-tutorial
valueExpressionCastSpec: TypeCast dataType typeModifier*;
valueExpressionAtom: unsignedNumericLiteral|generalLiteral|countAllExpression
    |scalarSubquery|caseExpression|LeftParen valueExpression unexpectedValueTail?? RightParen|castSpecification
    |nullSpecification|truthValue|variableExpression|generalValueSpecification|functionCallExpression|aggregateExpression|valueReference|anyWordsWithProperty;

variableExpression: BatchVariableName|ClientVariableName|namedParameter|anonymouseParameter;
namedParameter: {isNamedParametersEnabled}? (Colon|CustomNamedParameterPrefix) Identifier;
anonymouseParameter: {isAnonymousParametersEnabled}? (QuestionMark|CustomAnonymousParameterMark);

numericPrimary: (valueExpressionPrimary|extractExpression);
factor: sign? numericPrimary;
term: factor ((Asterisk|Solidus) factor)*;
// numericValueExpression: term (sign term)*;

characterPrimary: (valueExpressionPrimary);
characterValueExpression: characterPrimary (ConcatenationOperator characterPrimary)*;

intervalPrimary: valueExpressionPrimary (intervalQualifier)?;
intervalFactor: sign? intervalPrimary;
intervalTerm: ((intervalFactor)|(term Asterisk intervalFactor)) ((Asterisk|Solidus) factor)*;
intervalValueExpression: ((intervalTerm)|(LeftParen datetimeValueExpression MinusSign anyWordsWithProperty RightParen intervalQualifier)) (sign intervalTerm)*;

datetimeValueExpression: (anyWordsWithProperty|(intervalValueExpression PlusSign anyWordsWithProperty)) (sign intervalTerm)*;
extractSource: (datetimeValueExpression|intervalValueExpression); // L

countAllExpression: COUNT LeftParen Asterisk RightParen;
extractExpression: EXTRACT LeftParen extractField FROM extractSource RightParen;
extractField: (datetimeField|timeZoneField);
datetimeField: (nonSecondDatetimeField|SECOND);
timeZoneField: (TIMEZONE_HOUR|TIMEZONE_MINUTE);

// constraints
constraintAttributes: (constraintCheckTime ((NOT)? DEFERRABLE)?|(NOT)? DEFERRABLE (constraintCheckTime)?);
constraintCheckTime: (INITIALLY DEFERRED|INITIALLY IMMEDIATE);
tableConstraintDefinition: (constraintNameDefinition)? tableConstraint (constraintCheckTime)?;
tableConstraint: (uniqueConstraintDefinition|referentialConstraintDefinition|checkConstraintDefinition);
uniqueConstraintDefinition: (UNIQUE|PRIMARY KEY) LeftParen uniqueColumnList RightParen;
uniqueColumnList: columnNameList;
referentialConstraintDefinition: FOREIGN KEY LeftParen referencingColumns RightParen referencesSpecification;
referencingColumns: referenceColumnList;

// order by
orderByClause: ORDER BY sortSpecificationList?;
limitClause: LIMIT valueExpression (OFFSET valueExpression)? (Comma valueExpression)?;
sortSpecificationList: sortSpecification (Comma (sortSpecification|unfinishedPart))* anyWordsWithProperty??;
sortSpecification: sortKey (orderingSpecification)?;
sortKey: valueReference | subqueryKey | columnIndex | anyWordsWithProperty;
columnIndex: UnsignedInteger;
orderingSpecification: (ASC|DESC);

// schema definition
sqlSchemaStatement: schemaDefinition|
    createCatalogDatabaseStatement|alterContainerStatement|dropCatalogDatabaseStatement|
    createNamedObjectStatement|createTriggerStatement|createTableStatement|createViewStatement|createIndexStatement|alterTableStatement|alterTriggerStatement|
    dropSchemaStatement|dropTableStatement|dropViewStatement|dropProcedureStatement|dropTriggerStatement|dropIndexStatement|dropCharacterSetStatement|
    alterNamedObjectStatement|dropNamedObjectStatement|renameNamedObjectStatement;
schemaDefinition: CREATE (OR REPLACE)? SCHEMA (IF NOT EXISTS)? schemaNameClause schemaCharacterSetSpecification? schemaElement*;
schemaNameClause: AUTHORIZATION schemaAuthorizationIdentifier|schemaName AUTHORIZATION schemaAuthorizationIdentifier|schemaName;
schemaAuthorizationIdentifier: authorizationIdentifier;
authorizationIdentifier: identifier;
schemaCharacterSetSpecification: DEFAULT CHARACTER SET characterSetSpecification;
schemaElement: createTableStatement|createViewStatement;

createTableStatement: createTableHead (tableName? createTableExtraHead tableElementList createTableTail)?;
createTableHead: CREATE (OR REPLACE)? (GLOBAL|LOCAL)? (TEMPORARY|TEMP)? TABLE (IF NOT EXISTS)? ;// here orReplace is MariaDB-specific only
createTableExtraHead: (OF identifier)?;
tableElementList: LeftParen tableElement (Comma tableElement)* RightParen;
tableElement: (columnDefinition|tableConstraintDefinition) anyUnexpected??;
createTableTail: ddlStatementTail?;
//                 createTableTailForValues? createTableTailOther*
//                 createTableTailPartition? createTableTailOther*
//                 createTableTailOnCommit? createTableTailOther*;
//createTableTailPartition: PARTITION BY (RANGE|LIST|HASH|anyUnexpected) LeftParen createTableTailPartitionColumnSpec (Comma createTableTailPartitionColumnSpec)* RightParen;
//createTableTailPartitionColumnSpec: (columnName|valueExpression) anyWordsWithProperty?;
//createTableTailOnCommit: ON COMMIT (DELETE|PRESERVE) ROWS;
//createTableTailForValues: FOR VALUES createTablePartitionValuesSpec|DEFAULT;
//createTablePartitionValuesSpec: IN LeftParen queryExpression (Comma queryExpression)* RightParen |
//                     FROM LeftParen (queryExpression | MINVALUE | MAXVALUE) (Comma queryExpression | MINVALUE | MAXVALUE)* RightParen
//                       TO LeftParen (queryExpression | MINVALUE | MAXVALUE) (Comma queryExpression | MINVALUE | MAXVALUE)* RightParen |
//                     WITH LeftParen MODULUS signedNumericLiteral Comma REMAINDER signedNumericLiteral RightParen;
//createTableTailOther: ((~(LeftParen|RightParen|Period|Semicolon|Comma|
//        PARTITION|ON|FOR
//    ))|(LeftParen anyUnexpected* RightParen))+;

createViewStatement: CREATE (OR REPLACE)? MATERIALIZED? VIEW tableName (LeftParen viewColumnList RightParen)? AS queryExpression (WITH (levelsClause)? CHECK OPTION)?;
viewColumnList: columnNameList;
levelsClause: (CASCADED|LOCAL);

// schema ddl
createIndexStatement: CREATE (OR REPLACE)? UNIQUE? indexKind? INDEX indexConcurrently? (IF NOT EXISTS)? (qualifiedName indexMethod? ON tableName|unnamedIndex)
    indexColumns? indexCondition? ddlStatementTail?;
createNamedObjectStatement: (CREATE (OR (REPLACE|ALTER))?|RECREATE) routineCreateModifier* createObjectKind (IF NOT EXISTS)? qualifiedName
    (routineDefinition|ddlStatementTail)?;
createObjectKind: FUNCTION|PROCEDURE|PROC|TABLE FUNCTION|SEQUENCE|SYNONYM|ROLE|USER;
alterNamedObjectStatement: ALTER alterObjectKind ifExistsSpec? qualifiedName routineSignature? setTableSchemaAction?
    (routineDefinition|ddlStatementTail)?;
alterObjectKind: VIEW|MATERIALIZED VIEW|INDEX|FUNCTION|PROCEDURE|PROC|SEQUENCE|SYNONYM;
dropIndexStatement: DROP INDEX CONCURRENTLY? ifExistsSpec? qualifiedName (ON tableName)? ddlStatementTail?;
dropNamedObjectStatement: DROP dropObjectKind ifExistsSpec? qualifiedName routineSignature? (Comma qualifiedName routineSignature?)* ddlStatementTail?;
dropObjectKind: FUNCTION|PROC|SEQUENCE|SYNONYM|ROLE|MATERIALIZED VIEW|identifier;
renameNamedObjectStatement: RENAME renameObjectKind qualifiedName TO qualifiedName (Comma qualifiedName TO qualifiedName)* ddlStatementTail?;
renameObjectKind: TABLE|VIEW|INDEX|SCHEMA|DATABASE|CATALOG|FUNCTION|PROCEDURE|SEQUENCE|SYNONYM|identifier;
routineSignature: LeftParen (routineArgument (Comma routineArgument?)* )? RightParen?;
ddlStatementTail: (~Semicolon)+;

createCatalogDatabaseStatement: CREATE (OR REPLACE)? containerKind (IF NOT EXISTS)? qualifiedName containerStatementTail?;
alterContainerStatement: ALTER alterContainerKind ifExistsSpec? qualifiedName alterContainerAction;
alterContainerAction: renameContainerAction|nonRenameContainerTail;
renameContainerAction: RENAME TO qualifiedName containerStatementTail?;
nonRenameContainerTail: ~(RENAME|Semicolon) (~Semicolon)*;
dropCatalogDatabaseStatement: DROP containerKind ifExistsSpec? qualifiedName containerStatementTail?;
containerKind: DATABASE|CATALOG;
alterContainerKind: SCHEMA|DATABASE|CATALOG;
containerStatementTail: (~Semicolon)+;
dropSchemaStatement: DROP SCHEMA ifExistsSpec? schemaName dropBehaviour?;
dropBehaviour: (CASCADE|RESTRICT);
alterTableStatement: ALTER anyWord* TABLE (IF EXISTS)? ONLY? (tableName (alterTableAction (Comma alterTableAction)*)?)?;
alterTableAction: addColumnDefinition|alterColumnDefinition|renameColumnDefinition|renameTableAction|dropColumnDefinition|addTableConstraintDefinition|dropTableConstraintDefinition|setTableSchemaAction|anyWordsWithProperty;
setTableSchemaAction: SET SCHEMA schemaName;
// RENAME of the table itself (PostgreSQL, Oracle, MySQL TO|AS|bare new name) or of a constraint or index of it; the new name is not a table reference
renameTableAction: RENAME ((TO|AS)? qualifiedName|(CONSTRAINT|INDEX|KEY) identifier TO identifier);
addColumnDefinition: ADD (COLUMN)? columnDefinition;
renameColumnDefinition: RENAME (COLUMN)? columnName TO identifier;
alterColumnDefinition: ALTER (COLUMN)? columnName alterColumnAction;
alterColumnAction: (setColumnDefaultClause|dropColumnDefaultClause);
setColumnDefaultClause: SET defaultClause;
dropColumnDefaultClause: DROP DEFAULT;
dropColumnDefinition: DROP (COLUMN ifExistsSpec? columnName?|columnName) dropBehaviour?;
addTableConstraintDefinition: ADD tableConstraintDefinition;
dropTableConstraintDefinition: DROP CONSTRAINT constraintName dropBehaviour;
dropTableStatement: DROP TABLE ifExistsSpec? (tableName (Comma tableName)*)? dropBehaviour?;
dropViewStatement: DROP VIEW ifExistsSpec?  (tableName (Comma tableName)*)? dropBehaviour?;
dropProcedureStatement: DROP PROCEDURE ifExistsSpec? qualifiedName ddlStatementTail?;
dropCharacterSetStatement: DROP CHARACTER SET characterSetName;
ifExistsSpec: IF EXISTS ;

// data statements
selectStatementSingleRow: SELECT (setQuantifier)? (topExpression)? selectList selectIntoClause tableExpression?;
selectIntoClause: INTO selectTargetList;
selectTargetList: selectTargetItem (Comma selectTargetItem)* Comma*;
selectTargetItem: parameterSpecification|tableName|anyUnexpected??;
deleteStatement: DELETE ((deleteTargets? FROM (deleteJoin|tableName? ((AS)? correlationName)?)|deleteTable) deleteSources? whereClause? returningClause?|unfinishedStatement);
insertStatement: INSERT (INTO (tableName insertAlias? insertHints? insertColumnsAndSource? insertRowAlias? insertConflict? returningClause?)?
    |insertTable insertHints? insertColumnsAndSource? insertRowAlias? insertConflict? returningClause?|unfinishedStatement);
insertColumnsAndSource: insertBracketQuery | LeftParen (insertColumnList | Asterisk)? (RightParen (queryExpression | insertWithQuery | DEFAULT VALUES)?)? | insertQuery;
insertColumnList: columnNameList;
topExpression: TOP anyValue PERCENT? (WITH TIES)?;

// UPDATE
updateStatement: UPDATE anyWordsWithProperty?? tableReference? (SET setClauseList? fromClause? whereClause? orderByClause? limitClause? anyWordsWithProperty?? returningClause?)?;
setClauseList: setClause (Comma setClause)*;
setClause: ((setTarget | setTargetList) (EqualsOperator updateSource?)?)|anyUnexpected??;
setTarget: columnName|qualifiedName;
setTargetList: LeftParen (setTarget (Comma setTarget?)*)? RightParen?;
updateSource: updateValue | (LeftParen updateValue? (Comma updateValue?)* RightParen?);
updateValue: valueExpression|DEFAULT;

// transactions
sqlTransactionStatement: (setTransactionStatement|setConstraintsModeStatement|commitStatement|rollbackStatement);
setTransactionStatement: SET TRANSACTION transactionMode (Comma transactionMode)*;
transactionMode: (isolationLevel|transactionAccessMode);
isolationLevel: ISOLATION LEVEL levelOfIsolation;
levelOfIsolation: (READ UNCOMMITTED|READ COMMITTED|REPEATABLE READ|SERIALIZABLE);
transactionAccessMode: (READ ONLY|READ WRITE);
setConstraintsModeStatement: SET CONSTRAINTS constraintNameList (DEFERRED|IMMEDIATE);
constraintNameList: (ALL|constraintName (Comma constraintName)*);
commitStatement: COMMIT (WORK)?;
rollbackStatement: ROLLBACK (WORK)?;

// session
sqlSessionStatement: (setCatalogStatement|setSchemaStatement|setNamesStatement|setSessionAuthorizationIdentifierStatement|setLocalTimeZoneStatement);
setCatalogStatement: SET CATALOG (identifier|valueSpecification);
valueSpecification: (literal|generalValueSpecification);
setSchemaStatement: SET SCHEMA (identifier|valueSpecification);
setNamesStatement: SET NAMES (identifier|valueSpecification);
setSessionAuthorizationIdentifierStatement: SET SESSION AUTHORIZATION valueSpecification;
setLocalTimeZoneStatement: SET TIME ZONE setTimeZoneValue;
setTimeZoneValue: (intervalValueExpression|LOCAL);

callStatement: (CALL|(EXEC|EXECUTE) (FUNCTION|PROCEDURE)?) qualifiedName? callStatementParams?;
callStatementParams: LeftParen (anyValue (Comma anyValue)*)? RightParen?;

// unknown keyword, data type or function name
anyWord: actualIdentifier;
anyValue: rowValueConstructor|searchCondition;
anyWordWithAnyValue: anyWord anyValue;
anyProperty: LeftParen (anyValue (Comma anyValue)*) RightParen;
anyWordsWithProperty: anyWord+ anyProperty?;
// An argument can still be missing. aggregateExpression reads such a call as well, but proposes no words
functionCallExpression: functionCallTargetName LeftParen functionCallOperand? (Comma functionCallOperand?|anyWord functionCallOperand)* RightParen overClause?;
functionCallTargetName: qualifiedName|IF;
functionCallOperand: anyValue;

aggregateExpression: actualIdentifier LeftParen aggregateExprParam+ orderByClause? separatorClause? RightParen (WITHIN GROUP LeftParen orderByClause RightParen)? (FILTER LeftParen WHERE searchCondition RightParen)?;
aggregateExprParam: DISTINCT|ALL|LIMIT|SEPARATOR|OFFSET|Comma|rowValueConstructor;
separatorClause: SEPARATOR valueExpression;

/*
All the logical boundary terms between query construct levels should be explicitly mentioned here for the anyUnexpected to NOT cross them
MATCH path = (a:RuleEnd)-[r:BeginAlternative|EndAlternativeBranch|EnterRule|ExitRule|Skip|Default*]->(b)-[t:Term]->(c),rrr2 = (f:RuleContainer)-[:RuleContains]->(a)
WHERE f.payload in ['naturalJoinTerm','searchCondition','selectSublist','tableReference'] return distinct t.payload
*/
anyUnexpected: ((~(LeftParen|RightParen|Period|Semicolon|Comma|
THEN|GROUP|HAVING|UNION|EXCEPT|WITH|INTERSECT|ORDER|ON|USING|WHERE|INTO|FROM|END|INSERT|LooseControlWord|MERGE|INSERT_CONFLICT|INSERT_DUPLICATE|RETURNING|SUBQUERY_WITH
))|unexpectedCase|(identifier Period)|(LeftParen anyUnexpected* RightParen))+;

tableHintKeywords: WITH | UPDATE | IN | KEY | JOIN | ORDER BY | GROUP BY;

nonReserved: COMMITTED | REPEATABLE | SERIALIZABLE | TYPE | UNCOMMITTED |
    CURRENT_USER | SESSION_USER | SYSTEM_USER | USER | VALUE | RIGHT | LEFT |
    DATE | DATABASE | YEAR | MONTH | DAY | HOUR | MINUTE | SECOND | ZONE |
    ACTION | ADD | AUTHORIZATION | BY | CASCADE | CASCADED | CATALOG | COALESCE | COMMIT | CONCURRENTLY |
    CONSTRAINTS | CORRESPONDING | COUNT | DEFERRABLE | DEFERRED | IMMEDIATE |
    EXTRACT | FULL | GLOBAL | LOCAL | INDICATOR | INITIALLY | INTERVAL | ISOLATION | KEY | LEVEL |
    NAMES | NO | NULLIF| ONLY | OVERLAPS| PARTIAL | PRESERVE | READ | RESTRICT | ROLLBACK | SCHEMA |
    SESSION | TEMPORARY | TIME | TIMESTAMP | TIMEZONE_HOUR | TIMEZONE_MINUTE | TRANSACTION |
    VIEW | WORK | WRITE | WITHOUT | ARRAY | DECLARE | REPLACE | TOP | PERCENT | TIES | IN | VAR | VARIABLE |
    INDEX | MATERIALIZED | ROLE | SEQUENCE | SYNONYM | AFTER | BEFORE | ATOMIC | BLOCK |
    CATCH | CLOSE | CURSOR | DEALLOCATE | DEFINER | EACH | ELSIF | FETCH | FIRST | FOR | HANDLER |
    INSTEAD | LANGUAGE | LAST | NEXT | OPEN | PRIOR | PROC | RECREATE | RELATIVE |
    NEW | OLD | REFERENCING | RETURN | RETURNS | ROW | SIGNAL | TRIGGER | TRY
;

// Keep new rules below the existing ones so their generated rule ids remain stable.
routineArgument: {namedRoutineArgumentAhead()}? signatureModifier* identifier signatureModifier* dataType typeModifier* signatureModifier* routineParameterDefault?
    | signatureModifier* dataType typeModifier*;
// Routine options can precede or follow the body; return declarations belong only to the preamble.
routineCreateModifier: DEFINER EqualsOperator qualifiedName|TEMP|TEMPORARY|
    {this.getInputStream().LA(1) != SQLStandardLexer.PROCEDURE &&
     this.getInputStream().LA(1) != SQLStandardLexer.PROC &&
     this.getInputStream().LA(1) != SQLStandardLexer.FUNCTION &&
     this.getInputStream().LA(1) != SQLStandardLexer.TRIGGER}? anyWord;
routineDefinition: routineSignature routinePreamble? routineTrailing?
    | routinePreamble routineTrailing?
    | routineTrailing;
routineDefinitionExtension: LANGUAGE (anyWord|StringLiteralContent)?|routineHeaderWord;
routineHeaderWord: {!returnClauseAhead() && this.getInputStream().LA(1) != SQLStandardLexer.LANGUAGE}? anyWord|StringLiteralContent;
routineBody: (AS|IS) routineBodyContent? | routineBodyContent;
routineBodyContent: dollarQuotedBody|characterStringLiteral|routineDeclarationsAndBlock|firebirdBlock|proceduralTryCatch|proceduralBlock
    |LeftParen directSqlDataStatement RightParen?|RETURN routineBodyTokens?|routineBodyTokens;
routineDeclarationsAndBlock: {this.getInputStream().LA(1) != SQLStandardLexer.DECLARE &&
    this.getInputStream().LA(1) != SQLStandardLexer.BEGIN}? (proceduralDeclaration Semicolon)+ proceduralBlock;
routineBodyTokens: (~(Semicolon|LANGUAGE|BEGIN|DECLARE|DoubleDollar|Dollar))+;

createTriggerStatement: (CREATE (OR (REPLACE|ALTER))?|RECREATE) routineCreateModifier* TRIGGER (IF NOT EXISTS)? qualifiedName
    triggerHeaderPart* triggerBody?;
alterTriggerStatement: ALTER TRIGGER ifExistsSpec? qualifiedName triggerHeaderPart* (triggerBody|ddlStatementTail)?;
dropTriggerStatement: DROP TRIGGER ifExistsSpec? qualifiedName (ON tableName)? (Comma qualifiedName (ON tableName)?)* dropBehaviour?;
triggerHeaderPart: (BEFORE|AFTER|INSTEAD OF) triggerEventList?
    | ON tableName | batchTriggerPart | FOR (EACH ROW|tableName) | REFERENCING triggerTransition+ | triggerCondition | anyWord | routineSignature;
triggerEventList: triggerEvent (OR triggerEvent|batchTriggerEvent)*;
triggerEvent: INSERT|UPDATE (OF columnNameList)?|DELETE|TRIGGER|anyWord;
triggerTransition: (NEW|OLD) (ROW|TABLE)? AS? identifier;
triggerBody: (AS|IS)? (dollarQuotedBody|characterStringLiteral|firebirdBlock|proceduralTryCatch|proceduralBlock|callStatement|routineBodyTokens);

anonymousBlockStatement: DO (LANGUAGE anyWord)? (dollarQuotedBody|characterStringLiteral|proceduralBlock)? (LANGUAGE anyWord)?
    | EXECUTE BLOCK routineSignature? (RETURNS routineSignature)? (AS|IS)? (firebirdBlock|proceduralBlock)?
    | proceduralBlock;

// The matching quote is checked before consuming each body item, including malformed or unfinished SQL.
dollarQuoteDelimiter: DoubleDollar|Dollar (~Dollar)? Dollar;
dollarQuotedBody: opening=dollarQuoteDelimiter dollarBodyContents[$opening.text]
    ({this.atDollarQuoteDelimiter($opening.text)}? dollarQuoteDelimiter)?;
dollarBodyContents[String opening]: ({!this.atDollarQuoteDelimiter($opening)}? dollarBodyElement)*;
// Branch and block delimiters belong to their enclosing IF/block, not loose body text.
dollarBodyElement: proceduralTryCatch|proceduralBlock|proceduralIf|proceduralCase|proceduralLoop|proceduralRepeat|cursorOperation|localRelationDeclaration|variableAssignmentStatement
    |createTableStatement|directSqlDataStatement
    | ~(BEGIN|DECLARE|IF|CASE|WHILE|LOOP|FOR|REPEAT|UNTIL|ELSE|ELSEIF|ELSIF|END);

// EOF retains incomplete editor input without allowing an inner block to end before arbitrary body tokens.
proceduralBlock: (DECLARE proceduralDeclarations)? BEGIN (NOT? ATOMIC)? proceduralStatements proceduralExceptionSection?
    (END identifier? | EOF);
proceduralDeclarations: (proceduralDeclaration Semicolon)*;
proceduralStatements: (proceduralStatement Semicolon?)*;
proceduralStatement: proceduralTryCatch|proceduralBlock|proceduralIf|proceduralCase|proceduralLoop|proceduralRepeat|localRoutineDeclaration
    |cursorDeclaration|cursorOperation|localRelationDeclaration|{this.getInputStream().LA(1) == SQLStandardLexer.DECLARE}? localVariableDeclaration
    |createTableStatement|dropTableStatement|selectStatementSingleRow|directSqlDataStatement
    |callStatement|variableAssignmentStatement|proceduralStatementTokens|looseControlWord;
localRoutineDeclaration: (FUNCTION|PROCEDURE|PROC) qualifiedName routineDefinition;
proceduralIf: {isGenericProceduralSyntax()}? IF proceduralCondition? (THEN proceduralStatements ((ELSIF|ELSEIF) proceduralCondition THEN proceduralStatements)*
    (ELSE proceduralStatements)? (END IF | EOF) | EOF)
    | {isTsqlProceduralSyntax()}? IF nativeProceduralCondition proceduralStatement Semicolon? (ELSE proceduralStatement)?
    | {isFirebirdProceduralSyntax()}? IF nativeProceduralCondition THEN proceduralStatement Semicolon? (ELSE proceduralStatement)?;
proceduralCase: CASE proceduralCaseCondition? (WHEN proceduralCondition THEN proceduralStatements)+
    (ELSE proceduralStatements)? END CASE?;
proceduralCaseCondition: (~(WHEN|THEN|Semicolon))+;
proceduralLoop: {isGenericProceduralSyntax()}? LOOP proceduralStatements END LOOP
    | {isGenericProceduralSyntax()}? (WHILE|FOR) proceduralCondition? (DO|LOOP) proceduralStatements END (LOOP|WHILE|FOR)
    | {isTsqlProceduralSyntax()}? WHILE nativeProceduralCondition proceduralStatement
    | {isFirebirdProceduralSyntax()}? WHILE nativeProceduralCondition DO proceduralStatement;
proceduralExceptionSection: EXCEPTION (WHEN proceduralCondition THEN proceduralStatements)+;
proceduralCondition: (~(THEN|DO|LOOP|Semicolon|BEGIN|DECLARE|END|ELSE|ELSEIF|ELSIF|EXCEPTION))+;
// Structured statement starts must not also enter the unknown-statement fallback.
proceduralStatementTokens: ~(LooseControlWord|Period|Semicolon|BEGIN|DECLARE|END|ELSE|ELSEIF|ELSIF|THEN|WHEN|IF|CASE|LOOP|WHILE|FOR|REPEAT|UNTIL|EXCEPTION|
    SELECT|WITH|INSERT|UPDATE|DELETE|MERGE|CALL|EXEC|EXECUTE|OPEN|FETCH|CLOSE|DEALLOCATE|FUNCTION|PROCEDURE|PROC)
    (~(LooseControlWord|Semicolon|BEGIN|END|ELSE|ELSEIF|ELSIF|THEN|WHEN|IF|CASE|LOOP|WHILE|FOR|REPEAT|UNTIL|EXCEPTION|SELECT|INSERT|UPDATE|DELETE|MERGE|ON)
    |ON ((UPDATE|DELETE) referentialAction)?)*;

// The cursor's query and any declared table shape remain visible as distinct syntax nodes.
cursorDeclaration: DECLARE? cursorName (anyWord* CURSOR|CURSOR) routineSignature? (FOR|IS) directSqlDataStatement?
    | DECLARE cursorName anyWord* CURSOR;
cursorOperation: OPEN cursorName (FOR (directSqlDataStatement|routineBodyTokens))?
    | FETCH cursorFetchDirection? (FROM|IN)? cursorName? (INTO (cursorName (Comma cursorName)*)?)?
    | CLOSE cursorName?
    | DEALLOCATE cursorName?;
cursorName: identifier;
cursorFetchDirection: NEXT|PRIOR|FIRST|LAST|RELATIVE signedNumericLiteral?;
localRelationDeclaration: DECLARE cursorName TABLE tableElementList?
    | DECLARE (GLOBAL|LOCAL)? (TEMPORARY|TEMP) TABLE (IF NOT EXISTS)? tableName? tableElementList?;
localVariableDeclaration: DECLARE? VARIABLE? (
    localTypedVariable (Comma localTypedVariable)*
    | identifier (Comma identifier)+ localVariableType? (DEFAULT valueExpression)?
    | identifier (DEFAULT valueExpression)?
);
// Native conditions have no permissive anyUnexpected tail: otherwise BEGIN/SELECT can become part of the condition.
nativeProceduralCondition: booleanTerm (OR booleanTerm)*;
firebirdBlock: {isFirebirdProceduralSyntax()}?
    ({this.getInputStream().LA(1) == SQLStandardLexer.DECLARE}? localVariableDeclaration Semicolon)* proceduralBlock;
// Occupy the former Firebird declaration slot to preserve the ids of subsequent generated rules.
// PL/SQL and PL/pgSQL initialise with :=. Without it the declaration section fails, and the script-variable alternative
// of sqlQuery or the raw routine body takes over the whole block.
localTypedVariable: identifier localVariableType ((EqualsOperator|DEFAULT|assignmentOperator) valueExpression)?;
// UNTIL ends the body, rather than being consumed by a permissive unknown statement.
proceduralRepeat: {isGenericProceduralSyntax()}? REPEAT proceduralStatements UNTIL proceduralRepeatCondition? (END REPEAT)?;
proceduralRepeatCondition: (~(END|Semicolon))+;
// T-SQL's END TRY / BEGIN CATCH delimit separate arms, not successive BEGIN/END blocks.
proceduralTryCatch: {isTsqlProceduralSyntax()}? BEGIN TRY proceduralStatements END TRY BEGIN CATCH proceduralStatements END CATCH;
// An anchored type (t%ROWTYPE, t.c%TYPE) names a relation or column, not a data type to resolve.
localVariableType: dataType typeModifier* | anchoredTypeReference;
typeArguments: LeftParen (anyValue (Comma anyValue?)* )? RightParen?;
typeModifier: {modifierAhead(false)}? anyWord;
signatureModifier: {modifierAhead(true)}? anyWord;
routineParameterDefault: (DEFAULT|EqualsOperator|Colon EqualsOperator) valueExpression?;
typeContinuation: typeModifier;
timeZoneQualifier: WITH|WITHOUT;
routinePreamble: routineDefinitionExtension* routineReturnClause routineDefinitionExtension*
    | routineDefinitionExtension+;
routineReturnClause: (RETURNS|RETURN) (TABLE routineResultList|routineResultList|dataType)?;
routineResultList: LeftParen (routineResultField (Comma routineResultField?)* )? RightParen?;
routineResultField: {namedRoutineArgumentAhead()}? identifier dataType typeModifier* | dataType typeModifier*;
routineTrailing: routineBody routineDefinitionExtension*;
// A declaration section cannot consume the BEGIN block it is supposed to precede.
proceduralDeclaration: localVariableDeclaration|cursorDeclaration|localRelationDeclaration|localRoutineDeclaration
    |proceduralCursorDeclaration|proceduralExceptionDeclaration|proceduralTypeDeclaration;
anchoredTypeReference: qualifiedName Percent anyWord;
// PL/SQL names the cursor after the keyword (CURSOR c [(params)] [RETURN type] IS query). It is a rule of its own, not
// an alternative of cursorDeclaration, so that CURSOR is not offered as a statement start wherever cursorDeclaration is.
proceduralCursorDeclaration: CURSOR cursorName routineSignature? (RETURN localVariableType)? IS directSqlDataStatement?;
proceduralExceptionDeclaration: identifier EXCEPTION;
// The lexer reads the colon of := as a named-parameter prefix when the dialect has more than one prefix (PostgreSQL).
assignmentOperator: (Colon|CustomNamedParameterPrefix) EqualsOperator;
// PL/SQL type definitions (TABLE OF, VARRAY, RECORD, REF CURSOR) declare no rows or variables; the body stays opaque.
proceduralTypeDeclaration: TYPE identifier (IS|AS) (~(Semicolon|BEGIN|DECLARE|END))+;
// What may follow a value in parentheses. The terms of a condition are left out: otherwise (a.x = b.y) is read as the value
// a.x with unknown text after it, and booleanPrimary never gets to read the condition and its names.
unexpectedValueTail: (~(LeftParen|RightParen|Period|Semicolon|Comma|
THEN|GROUP|HAVING|UNION|EXCEPT|WITH|INTERSECT|ORDER|ON|USING|WHERE|INTO|FROM|
EqualsOperator|NotEqualsOperator|LessThanOperator|GreaterThanOperator|LessThanOrEqualsOperator|GreaterThanOrEqualsOperator|Tilda|REGEXP|
AND|OR|IS|IN|NOT|BETWEEN|LIKE|ILIKE|MATCH|OVERLAPS
)|(identifier Period)|(LeftParen anyUnexpected* RightParen))+;
// MySQL and T-SQL name the tables whose rows go before FROM.
deleteTargets: qualifiedName tupleRefSuffix? (Comma qualifiedName tupleRefSuffix?)*;
deleteSources: (USING|FROM) tableReference (Comma fromClauseTerm)*;
deleteTable: tableName;
deleteJoin: joinedTable;

// INSERT t (…): T-SQL, MySQL. A rule of its own, because not every database takes it
insertTable: tableName;

// Nothing after the first word of a statement. A rule of its own, so that the words of the next statement are not proposed there
unfinishedStatement: ;

// The END of a CASE does not end the block around unknown text.
unexpectedCase: CASE (anyUnexpected|THEN)* END;

// A block word of a body that is not complete (SQLStandardAnalyzer): the statements are read without the blocks.
looseControlWord: LooseControlWord;

// MERGE of SQL Server, Oracle and PostgreSQL. Every part may be missing, because the statement is read while it is being typed
mergeStatement: mergeWord topExpression? INTO? ONLY? mergeTarget? (USING mergeSource (ON searchCondition?)? mergeBranch* mergeTail*)?;
// A rule of its own, so that the word is not proposed where a statement starts: not every database takes it
mergeWord: MERGE;
// T-SQL writes the hints before the alias
mergeTarget: nonjoinedTableReference correlationSpecification?;
mergeSource: tableReference;
mergeBranch: WHEN NOT? (MATCHED mergeSide? (AND searchCondition?)? (THEN mergeAction?)?)?;
mergeSide: BY anyWord?; // BY SOURCE, BY TARGET
mergeAction: mergeUpdate|mergeInsert|mergeDelete|DO anyWord?;
mergeUpdate: UPDATE (SET setClauseList? whereClause? mergeDelete?)?;
mergeDelete: DELETE whereClause?;
mergeInsert: INSERT mergeColumns? ((anyWord anyWord anyWord)? VALUES mergeValues?|DEFAULT VALUES?)? whereClause?;
mergeColumns: LeftParen (setTarget (Comma setTarget?)*)? RightParen;
mergeValues: LeftParen (updateValue (Comma updateValue?)* unexpectedValueTail??)? RightParen;
// OUTPUT, RETURNING, OPTION and LOG ERRORS. The first word has a token of its own: with any word here, the prediction in other
// statements would take a word after an expression for this rule
mergeTail: MERGE_TAIL (mergeOptions|selectList)? mergeTailTarget?;
mergeOptions: LeftParen (~(LeftParen|RightParen|Semicolon)|mergeOptions)* RightParen;
mergeTailTarget: INTO (~(LeftParen|RightParen|Semicolon|MERGE_TAIL|MERGE|SELECT|INSERT|UPDATE|DELETE|BEGIN|END|ELSE|ELSEIF|ELSIF|IF|WHILE|DECLARE|EXCEPTION)
    |mergeOptions)*;

// The rows of an INSERT without a list of columns. Unlike queryExpression it does not start with a table or a bracket, so that no
// tables are proposed behind the table to insert into
insertQuery: insertWithQuery|simpleTable intersectTerm* (unionTerm|exceptTerm)*|DEFAULT VALUES;
insertWithQuery: withClause queryExpression;
// INSERT INTO t WITH (TABLOCK) of T-SQL
insertHints: WITH anyProperty;

// What an INSERT does with a row that exists: ON CONFLICT of PostgreSQL and SQLite, ON DUPLICATE KEY UPDATE of MySQL. The ON has a
// token of its own, because the ON of a join can stand in the same place
insertConflict: INSERT_CONFLICT anyWord insertConflictTarget? (DO (insertConflictUpdate|insertConflictNothing)?)?
    |INSERT_DUPLICATE anyWord (KEY insertDuplicateUpdate?)?;
insertDuplicateUpdate: UPDATE setClauseList?;
insertConflictTarget: LeftParen (insertConflictKey (Comma insertConflictKey?)*)? RightParen? whereClause?|ON CONSTRAINT constraintName?;
insertConflictKey: valueExpression anyWordsWithProperty??;
insertConflictNothing: anyWord;
insertConflictUpdate: UPDATE (SET (setClauseList whereClause?)?)?;

// The rows an INSERT, UPDATE or DELETE gives back. The word has a token of its own, as in mergeTail
returningClause: RETURNING selectList? mergeTailTarget?;

// INSERT INTO t (SELECT …). A rule of its own, so that no tables are proposed where the first column goes
insertBracketQuery: LeftParen insertWithQuery RightParen?|{this.getInputStream().LA(1) == SQLStandardLexer.LeftParen}? queryExpression;

// WHEN (new.a <> old.a) of a trigger
triggerCondition: WHEN searchCondition?;

// SELECT raise(abort, '…') WHERE new.a IS NULL: a condition without FROM. A rule of its own, because not every database takes it
selectCondition: whereClause orderByClause? limitClause?;

// VALUES () and VALUES (, 1): the first value is not written yet. The bracket has a token of its own, so that the rows of a long INSERT
// are not read twice to tell the two apart. The value behind it is never there: it says what can be written at this place
unfinishedRow: UNFINISHED_ROW rowValueConstructorElement? (Comma rowValueConstructorElement?)* RightParen;

indexColumns: LeftParen indexColumn? (Comma indexColumn?)* RightParen;
indexColumn: valueExpression indexColumnOptions?;
indexColumnOptions: (~(Comma|LeftParen|RightParen|Semicolon))+;

// INSERT INTO t AS x (…) of PostgreSQL and SQLite, VALUES (…) AS new of MySQL
insertAlias: AS identifier?;
insertRowAlias: AS (identifier (LeftParen columnNameList RightParen)?)?;

// CAST( AS int): the value is not written yet. A rule of its own, so that no AS is proposed where the value goes
unfinishedCast: AS;

// CREATE INDEX … WHERE …: an index of some of the rows. A rule of its own, because not every database takes it
indexCondition: indexOptions?? WHERE searchCondition?;
indexOptions: (~(WHERE|Semicolon))+;
// Nothing is written yet behind AND, OR or NOT, behind the condition of a WHEN, or behind a comma of ORDER BY or GROUP BY.
// Without it the word falls to the rules for unknown text: anyUnexpected, and ddlStatementTail in a CREATE INDEX … WHERE. A rule of its
// own, so that what stands behind the condition is not proposed there
unfinishedPart: ;

// CREATE CLUSTERED COLUMNSTORE INDEX, CREATE PRIMARY XML INDEX, CREATE BITMAP INDEX: each database has other kinds. Rules of their own,
// so that their words are not proposed where the database doesn't take them
indexKind: PRIMARY? Identifier Identifier?;
indexConcurrently: CONCURRENTLY;
// CREATE INDEX ON t (a) of PostgreSQL, CREATE FULLTEXT INDEX ON t (a) of SQL Server
unnamedIndex: ON tableName;
// CREATE INDEX i USING btree ON t (a) of MySQL and MariaDB
indexMethod: USING anyWord;
// CROSS APPLY and OUTER APPLY of SQL Server and Oracle
applyWords: APPLY_JOIN anyWord;

// The heading of a T-SQL trigger. Its first words have tokens of their own, so that the triggers of other databases are read as if this
// rule weren't there: a predicate is not asked while the parser looks ahead
batchTriggerPart: TRIGGER_FOR triggerEventList? | TRIGGER_OPTION (FOR anyWord|batchTriggerOption (TRIGGER_COMMA batchTriggerOption)*);
batchTriggerEvent: TRIGGER_COMMA triggerEvent?;
batchTriggerOption: (EXECUTE|EXEC) AS (characterStringLiteral|anyWord)|anyWord;

// A subquery that starts with a WITH. The WITH has a token of its own, as in mergeTail, so that the one of a statement is read as if
// this rule weren't there
subqueryWithQuery: SUBQUERY_WITH RECURSIVE? cteList queryExpression;

// A key of ORDER BY or GROUP BY that starts with a subquery
subqueryKey: subquery ((ConcatenationOperator|Asterisk|Solidus|sign) (valueExpression|unfinishedPart))?;
