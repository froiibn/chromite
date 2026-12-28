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

import org.jkiss.code.NotNull;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.data.PostgreArrayValueHandler;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataBulkLoader;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Bulk loader based on CopyManager
 *
 * //        new CopyManager((BaseConnection) conn)
 * //            .copyIn(
 * //                "COPY table1 FROM STDIN (FORMAT csv)",
 * //                new BufferedReader(new FileReader("data.csv"))
 * //            );
 *
 * 설계: COPY는 SQL이 아니라 값을 읽는다. 그래서 칸에는 SQL 글(NATIVE)이 아니라 배열의 요소와 같은 값의 글
 * ({@link PostgreArrayValueHandler#getServerText})을 쓴다. COPY에는 넣을 열의 목록을 준다: 목록이 없으면 서버가 테이블의 모든 열을
 * 기다린다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: bytea 값을 COPY가 읽는 16진수 글로 씀. 함수를 부르는 SQL 글(decode(…))의 글자가 값으로 저장되었다
 *   (작업 1012, docs/chromite/swing-data-transfer.md "이진 열에 넣는 글")
 * - 2026-12-28 Chromite: 모든 형식을 값의 글로 씀. XML이 글자 "[XML]"로 저장되었다 (작업 1063, docs/chromite/swing-data-transfer.md
 *   "PostgreSQL 값의 글")
 * - 2026-12-28 Chromite: 짝지은 열만 이름으로 보내고, 테이블이 가진 열 목록을 바꾸지 않음. 일부 열만 짝지으면 실패했고, 테이블이 시스템
 *   열을 잃었다 (작업 1063, docs/chromite/swing-data-transfer.md "대량 로드의 열")
 * - 2026-12-28 Chromite: 임시 파일을 끝까지 쓰지 못하면 COPY를 보내지 않고 오류로 끝냄. 파일은 실패하거나 취소해도 닫고 지움
 *   (작업 1096, docs/chromite/swing-data-transfer.md "대량 로드의 오류")
 * - 2026-12-29 Chromite: COPY가 {@link JDBCTransactionStart}를 지움: 문장의 층을 거치지 않는 쓰기 (작업 1139,
 *   docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 */
public class PostgreCopyLoader implements DBSDataBulkLoader, DBSDataBulkLoader.BulkLoadManager {

    private static final Log log = Log.getLog(PostgreCopyLoader.class);

    private final PostgreDataSource dataSource;
    private PostgreTableReal table;
    private Object copyManager;
    private Method copyInMethod;
    private Writer csvWriter;
    private Path csvFile;

    private List<AttrMapping> mappings;

    private int copyBufferSize = 100 * 1024;

    private static class AttrMapping {
        PostgreTableColumn tableAttr;
        DBDValueHandler valueHandler;
        int srcPos;

        AttrMapping(PostgreTableColumn tableAttr, DBDValueHandler valueHandler, int srcPos) {
            this.tableAttr = tableAttr;
            this.valueHandler = valueHandler;
            this.srcPos = srcPos;
        }
    }

    public PostgreCopyLoader(PostgreDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @NotNull
    @Override
    public BulkLoadManager createBulkLoad(
        @NotNull DBCSession session,
        @NotNull DBSDataContainer dataContainer,
        @NotNull DBSAttributeBase[] attributes,
        @NotNull DBCExecutionSource source,
        int batchSize,
        @NotNull Map<String, Object> options) throws DBCException
    {
        this.table = (PostgreTableReal) dataContainer;
        try {
            // Use reflection to create copy manager
            Connection pgConnection = ((JDBCSession) session).getOriginal();
            ClassLoader driverClassLoader = pgConnection.getClass().getClassLoader();

            Class<?> baseConnectionClass = Class.forName("org.postgresql.core.BaseConnection", true, driverClassLoader);
            Class<?> copyManagerClass = Class.forName("org.postgresql.copy.CopyManager", true, driverClassLoader);

            // Get method copyIn(final String sql, Reader from, int bufferSize)
            copyInMethod = copyManagerClass.getMethod("copyIn", String.class, Reader.class, Integer.TYPE);

            copyManager = copyManagerClass.getConstructor(baseConnectionClass).newInstance(pgConnection);

            Path tempFolder = DBWorkbench.getPlatform().getTempFolder(session.getProgressMonitor(), "postgesql-copy-datasets");
            csvFile = tempFolder.resolve(CommonUtils.escapeFileName(table.getFullyQualifiedName(DBPEvaluationContext.DML)) + "-" + System.currentTimeMillis() + ".csv");  //$NON-NLS-1$ //$NON-NLS-2$
            try {
                Files.createFile(csvFile);
            } catch (IOException ex) {
                throw new IOException("Can't create CSV file " + csvFile);
            }

            csvWriter = new BufferedWriter(
                Files.newBufferedWriter(csvFile, StandardCharsets.UTF_8),
                copyBufferSize
                );

            mappings = new ArrayList<>();
            for (PostgreTableColumn attr : CommonUtils.safeList(table.getAttributes(session.getProgressMonitor()))) {
                int srcPos = ArrayUtils.indexOf(attributes, attr);
                if (srcPos >= 0) {
                    mappings.add(new AttrMapping(attr, DBUtils.findValueHandler(session, attr), srcPos));
                }
            }
        } catch (Exception e) {
            close();
            throw new DBCException("Can't instantiate CopyManager", e);
        }
        return this;
    }

    @Override
    public void addRow(@NotNull DBCSession session, @NotNull Object[] attributeValues) throws DBCException {
        StringBuilder line = new StringBuilder();
        boolean hasCell = false;
        for (AttrMapping mapping : mappings) {
            if (hasCell) {
                line.append(",");
            }
            Object srcValue = attributeValues[mapping.srcPos];
            if (!DBUtils.isNullValue(srcValue)) {
                if (srcValue instanceof Number) {
                    line.append(srcValue);
                } else {
                    line.append(convertStringValueToCell(
                        PostgreArrayValueHandler.getServerText(mapping.tableAttr, mapping.valueHandler, srcValue)));
                }
            }
            hasCell = true;
        }
        line.append("\n");
        try {
            csvWriter.write(line.toString());
        } catch (IOException e) {
            throw stopLoad(e);
        }
    }

    /**
     * After this nothing can be added to the file or sent: it is closed and deleted.
     */
    @NotNull
    private DBCException stopLoad(@NotNull IOException error) {
        close();
        return new DBCException("Can't write the temporary file of the bulk load " + csvFile + ": " + error.getMessage(), error);
    }

    @NotNull
    static String convertStringValueToCell(@NotNull String strValue) {
        // COPY uses backslash as ESCAPE: escape existing backslashes before adding escaped quotes.
        return '"' +
            strValue.replace("\\", "\\\\").replace("\"", "\\\"") +
            '"';
    }

    @Override
    public void flushRows(@NotNull DBCSession session) throws DBCException {
        try {
            csvWriter.flush();
        } catch (IOException e) {
            throw stopLoad(e);
        }
    }

    @Override
    public void finishBulkLoad(@NotNull DBCSession session) throws DBCException {
        try {
            csvWriter.close();
        } catch (IOException e) {
            // The server can't tell that rows are missing at the end of the file
            throw stopLoad(e);
        }

        String tableFQN = table.getFullyQualifiedName(DBPEvaluationContext.DML);

        session.getProgressMonitor().subTask("Copy into " + tableFQN);

        String columns = mappings.stream().map(mapping -> DBUtils.getQuotedIdentifier(mapping.tableAttr)).collect(Collectors.joining(","));
        String queryText = "COPY " + tableFQN + " (" + columns + ") FROM STDIN (FORMAT CSV, ESCAPE E'\\\\')";

        try {
            Object rowCount;
            try (Reader csvReader = Files.newBufferedReader(csvFile, StandardCharsets.UTF_8)) {
                JDBCTransactionStart.forget(((JDBCSession) session).getOriginal());
                rowCount = copyInMethod.invoke(copyManager, queryText, csvReader, copyBufferSize);
            }

            // Commit changes
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
            if (txnManager != null && !txnManager.isAutoCommit()) {
                session.getProgressMonitor().subTask("Commit COPY");
                txnManager.commit(session);
            }

            log.debug("CSV has been imported (" + rowCount + ")");
        } catch (Throwable e) {
            if (e instanceof InvocationTargetException) {
                e = ((InvocationTargetException) e).getTargetException();
            }
            throw new DBCException("Error copying dataset on remote server: " + e.getMessage(), e);
        }
    }

    @Override

    public void close() {
        if (csvWriter != null) {
            try {
                csvWriter.close();
            } catch (IOException e) {
                // After a failed or canceled load. The file is not read any more
                log.debug("Error closing CSV file " + csvFile, e);
            }
        }
        if (csvFile != null && Files.exists(csvFile)) {
            try {
                Files.delete(csvFile);
            } catch (IOException e) {
                log.debug("Error deleting CSV file " + csvFile, e);
                csvFile.toFile().deleteOnExit();
            }
        }
    }
}
