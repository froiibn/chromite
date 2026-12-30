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
package com.seizia.chromite.ext.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.ext.generic.model.GenericTable;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.h2.model.H2MetaModel;
import com.seizia.chromite.junit.StaticFieldOverride;
import com.seizia.chromite.junit.ThreadSafeDeepStubs;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceInfo;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPPlatform;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.runtime.DBWorkbench;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.Mockito;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import java.sql.SQLException;
import java.sql.Types;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 설계: 여러 열의 키가 적힌 순서로 읽히는지를 앱의 읽는 길({@code GenericTableBase.getConstraints}, 키 캐시, 메타 모델) 전체로 확인한다.
 * H2와 Derby의 드라이버는 시험 환경에 없고 내려받아야 하므로 결과 집합만 흉내 낸다. H2 2.x의 순서는 조회문이 어느 보기에서 읽느냐에 달려
 * 있어, 흉내 낸 서버는 받은 조회문을 보고 답한다({@link #readH2Keys}): 순서가 있는 보기에서 {@code KEY_SEQ}를 읽지 않으면 그 열을 주지 않는다.
 * 키 캐시는 단위 시험 플랫폼에서 읽기를 건너뛰므로 플랫폼도 흉내 낸다. 다른 스레드도 그 플랫폼을 부른다({@link ThreadSafeDeepStubs}).
 *
 * 변경 이력:
 * - 2026-12-29 만듦 (작업 1186: 1153의 회귀 테스트, docs/chromite/generic-keys.md "키 열의 순서")
 * - 2026-12-30 가끔 {@code isUnitTestMode}에서 ClassCastException으로 실패하던 것을 고침 (작업 1374)
 */
@Isolated
public class KeyColumnOrderTest {

    private static final String DERBY_BUNDLE = "com.seizia.chromite.ext.derby";
    // The first part of the statement takes the position from the alias of KEY_COLUMN_USAGE
    private static final Pattern KEY_POSITION = Pattern.compile("\\b(\\w+)\\.ORDINAL_POSITION AS KEY_SEQ\\b.*\\bKEY_COLUMN_USAGE \\1\\b", Pattern.DOTALL);

    private final VoidProgressMonitor monitor = new VoidProgressMonitor();
    private final GenericDataSource dataSource = Mockito.mock(GenericDataSource.class);
    private final JDBCSession session = Mockito.mock(JDBCSession.class);
    private StaticFieldOverride workbench;

    @BeforeEach
    public void setUp() throws Exception {
        workbench = new StaticFieldOverride(DBWorkbench.class, "platform", Mockito.mock(DBPPlatform.class, new ThreadSafeDeepStubs()));

        DBPDataSourceInfo info = Mockito.mock(DBPDataSourceInfo.class);
        Mockito.when(info.supportsReferentialIntegrity()).thenReturn(true);
        JDBCRemoteInstance instance = Mockito.mock(JDBCRemoteInstance.class);
        JDBCExecutionContext context = Mockito.mock(JDBCExecutionContext.class);
        Mockito.when(dataSource.getContainer()).thenReturn(Mockito.mock(DBPDataSourceContainer.class));
        Mockito.when(dataSource.getInfo()).thenReturn(info);
        Mockito.when(dataSource.getSQLDialect()).thenReturn(new GenericSQLDialect());
        Mockito.when(dataSource.hasDefaultInstance()).thenReturn(true);
        Mockito.when(dataSource.getDefaultInstance()).thenReturn(instance);
        Mockito.doReturn(context).when(instance).getDefaultContext(Mockito.any(), Mockito.anyBoolean());
        Mockito.when(context.openSession(Mockito.any(), Mockito.any(), Mockito.any())).thenReturn(session);
        Mockito.when(session.getDataSource()).thenReturn(dataSource);
        Mockito.when(session.getProgressMonitor()).thenReturn(monitor);
    }

    @AfterEach
    public void tearDown() throws IllegalAccessException {
        workbench.close();
    }

    @Test
    public void readsH2KeysInDeclaredOrder() throws Exception {
        GenericTableBase table = createTable(createSchema(new H2MetaModel(), true), "K", "A", "B", "C");
        answerQueries(KeyColumnOrderTest::readH2Keys);

        assertKeyColumns(table, "PK_K", "C", "A");
        assertKeyColumns(table, "UQ_K", "C", "B");
    }

    @Test
    public void readsH2Version1KeysInDeclaredOrder() throws Exception {
        GenericTableBase table = createTable(createSchema(new H2MetaModel(), false), "K", "A", "B", "C");
        answerQueries(sql -> List.of(
            Map.of("TABLE_NAME", "K", "PK_NAME", "PK_K", "CONSTRAINT_TYPE", "PRIMARY KEY", "COLUMN_LIST", "C,A"),
            Map.of("TABLE_NAME", "K", "PK_NAME", "UQ_K", "CONSTRAINT_TYPE", "UNIQUE", "COLUMN_LIST", "C,B")));

        assertKeyColumns(table, "PK_K", "C", "A");
        assertKeyColumns(table, "UQ_K", "C", "B");
    }

    @Test
    public void readsDerbyKeysInDeclaredOrder() throws Exception {
        GenericTableBase table = createTable(createSchema(createDerbyMetaModel(), true), "K", "A", "B", "C");
        answerQueries(sql -> List.of(
            Map.of("TABLE_NAME", "K", "PK_NAME", "PK_K", "TYPE", "P", "DESCRIPTOR", new DerbyDescriptor(3, 1)),
            Map.of("TABLE_NAME", "K", "PK_NAME", "UQ_K", "TYPE", "U", "DESCRIPTOR", new DerbyDescriptor(3, 2))));

        assertKeyColumns(table, "PK_K", "C", "A");
        assertKeyColumns(table, "UQ_K", "C", "B");
    }

    /**
     * {@code FOREIGN KEY (X, Y) REFERENCES K (A, C)} to {@code PRIMARY KEY (C, A)}.
     */
    @Test
    public void keepsColumnPairsOfForeignKeyToSuchKey() throws Exception {
        GenericSchema schema = createSchema(new H2MetaModel(), true);
        GenericTableBase table = createTable(schema, "K", "A", "B", "C");
        GenericTableBase child = createTable(schema, "F", "X", "Y");
        Mockito.when(dataSource.findTable(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.eq("K"))).thenReturn(table);
        answerQueries(KeyColumnOrderTest::readH2Keys);
        JDBCDatabaseMetaData metaData = Mockito.mock(JDBCDatabaseMetaData.class);
        JDBCResultSet importedKeys = createResultSet(List.of(
            Map.of("FKTABLE_NAME", "F", "FK_NAME", "FK_F", "PKTABLE_NAME", "K", "PK_NAME", "PK_K", "FKCOLUMN_NAME", "X", "PKCOLUMN_NAME", "A", "KEY_SEQ", 1),
            Map.of("FKTABLE_NAME", "F", "FK_NAME", "FK_F", "PKTABLE_NAME", "K", "PK_NAME", "PK_K", "FKCOLUMN_NAME", "Y", "PKCOLUMN_NAME", "C", "KEY_SEQ", 2)));
        JDBCPreparedStatement statement = createStatement(importedKeys);
        Mockito.when(session.getMetaData()).thenReturn(metaData);
        Mockito.when(metaData.getImportedKeys(Mockito.any(), Mockito.any(), Mockito.any())).thenReturn(importedKeys);
        Mockito.when(importedKeys.getSourceStatement()).thenReturn(statement);

        Collection<? extends GenericTableForeignKey> foreignKeys = child.getAssociations(monitor);
        Assertions.assertNotNull(foreignKeys);
        Assertions.assertEquals(1, foreignKeys.size());
        GenericTableForeignKey foreignKey = foreignKeys.iterator().next();
        Assertions.assertEquals(List.of("X", "Y"), getNames(DBUtils.getEntityAttributes(monitor, foreignKey)));
        Assertions.assertEquals(List.of("A", "C"), getNames(DBUtils.getReferencedAttributes(monitor, foreignKey)));
        DBSEntityReferrer key = foreignKey.getReferencedConstraint();
        Assertions.assertNotNull(key);
        Assertions.assertEquals(List.of("C", "A"), getNames(DBUtils.getEntityAttributes(monitor, key)));
    }

    /**
     * What H2 2.x answers for {@code PRIMARY KEY (C, A)} and {@code UNIQUE (C, B)}. The rows are in the order of the table's
     * columns: the views promise none. Only KEY_COLUMN_USAGE has the position in the key.
     */
    @NotNull
    private static List<Map<String, Object>> readH2Keys(@NotNull String sql) {
        boolean withPosition = KEY_POSITION.matcher(sql).find();
        return List.of(
            h2Row("PK_K", "PRIMARY KEY", "A", withPosition ? 2 : null),
            h2Row("PK_K", "PRIMARY KEY", "C", withPosition ? 1 : null),
            h2Row("UQ_K", "UNIQUE", "B", withPosition ? 2 : null),
            h2Row("UQ_K", "UNIQUE", "C", withPosition ? 1 : null));
    }

    @NotNull
    private static Map<String, Object> h2Row(@NotNull String key, @NotNull String type, @NotNull String column, @Nullable Integer position) {
        return position == null
            ? Map.of("TABLE_NAME", "K", "PK_NAME", key, "CONSTRAINT_TYPE", type, "COLUMN_NAME", column)
            : Map.of("TABLE_NAME", "K", "PK_NAME", key, "CONSTRAINT_TYPE", type, "COLUMN_NAME", column, "KEY_SEQ", position);
    }

    private void assertKeyColumns(@NotNull GenericTableBase table, @NotNull String keyName, @NotNull String... columns) throws DBException {
        GenericUniqueKey key = DBUtils.findObject(table.getConstraints(monitor), keyName);
        Assertions.assertNotNull(key, keyName);
        Assertions.assertEquals(List.of(columns), getNames(DBUtils.getEntityAttributes(monitor, key)));
    }

    @NotNull
    private static List<String> getNames(@NotNull Collection<? extends DBPNamedObject> objects) {
        return objects.stream().map(DBPNamedObject::getName).toList();
    }

    /**
     * Derby's bundle does not export its model.
     */
    @NotNull
    private static GenericMetaModel createDerbyMetaModel() throws ReflectiveOperationException {
        Bundle derby = Arrays.stream(FrameworkUtil.getBundle(KeyColumnOrderTest.class).getBundleContext().getBundles())
            .filter(bundle -> DERBY_BUNDLE.equals(bundle.getSymbolicName()))
            .findFirst().orElseThrow();
        return (GenericMetaModel) derby.loadClass(DERBY_BUNDLE + ".model.DerbyMetaModel").getConstructor().newInstance();
    }

    @NotNull
    private GenericSchema createSchema(@NotNull GenericMetaModel metaModel, boolean version2) {
        Mockito.when(dataSource.getMetaModel()).thenReturn(metaModel);
        Mockito.when(dataSource.isServerVersionAtLeast(2, 0)).thenReturn(version2);
        return new GenericSchema(dataSource, null, "S");
    }

    @NotNull
    private static GenericTableBase createTable(@NotNull GenericSchema schema, @NotNull String name, @NotNull String... columns) {
        GenericTableBase table = new GenericTable(schema, name, "TABLE", Mockito.mock(JDBCResultSet.class));
        for (int i = 0; i < columns.length; i++) {
            table.addAttribute(new GenericTableColumn(table, columns[i], "INTEGER", Types.INTEGER, Types.INTEGER, i + 1, 10, 10, 0, 10, 10,
                false, null, null, false, false));
        }
        return table;
    }

    private void answerQueries(@NotNull Function<String, List<Map<String, Object>>> server) throws SQLException {
        Mockito.when(session.prepareStatement(Mockito.anyString())).thenAnswer(
            call -> createStatement(createResultSet(server.apply(call.getArgument(0)))));
    }

    @NotNull
    private static JDBCPreparedStatement createStatement(@NotNull JDBCResultSet resultSet) throws SQLException {
        JDBCPreparedStatement statement = Mockito.mock(JDBCPreparedStatement.class);
        Mockito.when(statement.getResultSet()).thenReturn(resultSet);
        return statement;
    }

    /**
     * Fails for a column that the rows don't have, as a driver does.
     */
    @NotNull
    private JDBCResultSet createResultSet(@NotNull List<Map<String, Object>> rows) throws SQLException {
        int[] row = {-1};
        JDBCResultSet resultSet = Mockito.mock(JDBCResultSet.class);
        Mockito.when(resultSet.getSession()).thenReturn(session);
        Mockito.when(resultSet.next()).thenAnswer(call -> ++row[0] < rows.size());
        Mockito.when(resultSet.getObject(Mockito.anyString())).thenAnswer(call -> getValue(rows.get(row[0]), call.getArgument(0)));
        Mockito.when(resultSet.getString(Mockito.anyString())).thenAnswer(call -> getValue(rows.get(row[0]), call.getArgument(0)).toString());
        Mockito.when(resultSet.getInt(Mockito.anyString())).thenAnswer(call -> getValue(rows.get(row[0]), call.getArgument(0)));
        return resultSet;
    }

    @NotNull
    private static Object getValue(@NotNull Map<String, Object> row, @NotNull String column) throws SQLException {
        Object value = row.get(column);
        if (value == null) {
            throw new SQLException("Column \"" + column + "\" not found");
        }
        return value;
    }

    /**
     * Stands for Derby's IndexDescriptor, whose method the model calls by its name: the table's column numbers in the order of the key.
     */
    public static class DerbyDescriptor {
        private final int[] positions;

        DerbyDescriptor(@NotNull int... positions) {
            this.positions = positions;
        }

        @NotNull
        public int[] baseColumnPositions() {
            return positions;
        }
    }
}
