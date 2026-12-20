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
package com.seizia.chromite.ext.postgresql.model;

import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.ext.postgresql.model.impls.yellowbrick.PostgreServerYellowBrick;
import com.seizia.chromite.model.DBPEvaluationContext;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

/**
 * 설계: the declaration and signature PostgreSQL routines write, with mocked schemas and argument types.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: the mocked argument type also gives its DDL name: the SQL signature, which the declaration uses, writes
 *   each argument type as the data type model writes it in DDL since defect 468, a catalog type by its name (task 608,
 *   docs/chromite/postgresql-routine-signature.md).
 */
public class PostgreProcedureDDLTest {
    @Test
    public void preservesQuotedParameterNamesAndYellowbrickReturnType() {
        PostgreProcedure procedure = createProcedure(true);
        PostgreDataType integerType = createType(procedure.getSchema(), "int4");
        procedure.params.add(new PostgreProcedureParameter(procedure, "Param1", integerType, PostgreProcedure.ArgumentMode.i, 1));
        procedure.params.add(new PostgreProcedureParameter(procedure, "a\"b", integerType, PostgreProcedure.ArgumentMode.i, 2));
        String ddl = procedure.generateFunctionDeclaration(null, "integer", "BEGIN RETURN 1; END;");
        Assertions.assertTrue(ddl.contains("my_proc(\"Param1\" int4, \"a\"\"b\" int4)"));
        Assertions.assertTrue(ddl.contains("RETURNS integer"));
        Assertions.assertTrue(ddl.contains("CREATE OR REPLACE PROCEDURE"));
    }

    @Test
    public void omitsReturnClauseForPostgresqlProcedures() {
        PostgreProcedure procedure = createProcedure(false);
        Assertions.assertFalse(procedure.generateFunctionDeclaration(null, "void", "").contains("RETURNS"));
    }

    @Test
    public void preservesFunctionReturnClause() {
        PostgreProcedure procedure = createProcedure(false);
        procedure.kind = PostgreProcedureKind.f;
        Assertions.assertTrue(procedure.generateFunctionDeclaration(null, "integer", "").contains("RETURNS integer"));
    }

    @Test
    public void skipsUnnamedParametersAndKeepsDisplayNamesUnquoted() {
        PostgreProcedure procedure = createProcedure(true);
        PostgreDataType type = createType(procedure.getSchema(), "int4");
        List<PostgreProcedureParameter> params = List.of(
            new PostgreProcedureParameter(procedure, "$1", type, PostgreProcedure.ArgumentMode.i, 1));
        Assertions.assertEquals("my_proc(int4)", PostgreProcedure.makeOverloadedName(
            procedure.getSchema(), "my_proc", params, true, true, true));
        Assertions.assertEquals("my_proc($1 int4)", PostgreProcedure.makeOverloadedName(
            procedure.getSchema(), "my_proc", params, false, true, false));
    }

    private PostgreProcedure createProcedure(boolean yellowbrick) {
        PostgreDataSource dataSource = Mockito.mock(PostgreDataSource.class);
        Mockito.when(dataSource.getSQLDialect()).thenReturn(new PostgreDialect());
        Mockito.when(dataSource.getServerType()).thenReturn(yellowbrick
            ? new PostgreServerYellowBrick(dataSource) : new PostgreServerPostgreSQL(dataSource));
        PostgreSchema schema = Mockito.mock(PostgreSchema.class);
        Mockito.when(schema.getDataSource()).thenReturn(dataSource);
        Mockito.when(schema.getName()).thenReturn("public");
        Mockito.when(schema.isPublicSchema()).thenReturn(true);
        PostgreProcedure procedure = new PostgreProcedure(schema);
        procedure.kind = PostgreProcedureKind.p;
        procedure.setName("my_proc");
        return procedure;
    }

    private PostgreDataType createType(PostgreSchema schema, String name) {
        PostgreDataType type = Mockito.mock(PostgreDataType.class);
        Mockito.when(type.getParentObject()).thenReturn(schema);
        Mockito.when(type.getName()).thenReturn(name);
        // As PostgreDataType writes a catalog type in DDL (the SQL signature uses it)
        Mockito.when(type.getFullyQualifiedName(DBPEvaluationContext.DDL)).thenReturn(name);
        return type;
    }
}
