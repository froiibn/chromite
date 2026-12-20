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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCConnectionImpl;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCDatabaseMetaDataImpl;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * A session of the generic SQL Server model: the driver's metadata calls and its current catalog run one at a time on each
 * JDBC connection.
 *
 * 설계: Microsoft JDBC 드라이버의 메타데이터 메서드(getTables, getColumns, getPrimaryKeys, getImportedKeys, getIndexInfo, getProcedures 들)는
 * 카탈로그를 받으면 연결의 DB를 그 카탈로그로 바꾸고(setCatalog), 연결마다 카탈로그 이름으로 캐시하는 준비된 문장으로 시스템 프로시저(sp_tables,
 * sp_pkeys 들)를 부르고, DB를 되돌린다. 이 세 걸음은 원자적이지 않다. 일반 모델은 한 메타데이터 연결에서 여러 작업(다시 연결한 뒤 열린 문서가
 * 노드를 다시 찾는 일, DDL·속성 읽기)이 동시에 메타데이터를 읽는다. 그러면 한 작업이 DB를 되돌린 뒤에 다른 작업의 프로시저가 연결의 기본 DB에서
 * 돌아 15250(개체 이름의 DB가 현재 DB가 아님)이나 빈 결과가 되고, 기본 DB에서 준비된 문장이 개체 DB의 이름으로 캐시되어 그 연결이 닫힐 때까지
 * 586(준비된 문장 핸들이 이 문맥에서 맞지 않음)이 난다. 그래서 이 세션은 드라이버의 {@link DatabaseMetaData} 호출과 연결의
 * {@link #getCatalog()}·{@link #setCatalog(String)}를 그 JDBC 연결 하나의 잠금 안에서 부른다. 한 연결은 한 번에 한 명령만 보내므로 잃는
 * 동시성은 없다. DB를 바꾸고 되돌리는 것은 드라이버가 메타데이터 연결에서 전처럼 하고, 앱이 세션의 DB를 바꾸는 일은 더하지 않는다. jTDS처럼
 * DB를 바꾸지 않는 드라이버에는 아무것도 달라지지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 만듦(결함 615, docs/chromite/model-fixes.md "일반 SQL Server 모델의 동시 메타데이터 읽기")
 */
public class SQLServerGenericConnectionImpl extends JDBCConnectionImpl {

    // One lock per JDBC connection, shared by all sessions on it; weak keys, so the lock goes with a closed connection
    private static final Map<Connection, Object> CONNECTION_LOCKS = Collections.synchronizedMap(new WeakHashMap<>());

    private volatile JDBCDatabaseMetaDataImpl lockedMetaData;

    public SQLServerGenericConnectionImpl(
        @NotNull JDBCExecutionContext context,
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionPurpose purpose,
        @NotNull String taskTitle
    ) {
        super(context, monitor, purpose, taskTitle);
    }

    @NotNull
    @Override
    public synchronized JDBCDatabaseMetaData getMetaData() throws SQLException {
        if (lockedMetaData == null) {
            Connection original = getOriginal();
            Object lock = getConnectionLock(original);
            DatabaseMetaData originalMetaData = original.getMetaData();
            DatabaseMetaData locked = (DatabaseMetaData) Proxy.newProxyInstance(
                SQLServerGenericConnectionImpl.class.getClassLoader(),
                new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, args) -> {
                    synchronized (lock) {
                        try {
                            return method.invoke(originalMetaData, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    }
                });
            lockedMetaData = new JDBCDatabaseMetaDataImpl(this, locked);
        }
        return lockedMetaData;
    }

    @Override
    public void setCatalog(String catalog) throws SQLException {
        Connection original = getOriginal();
        synchronized (getConnectionLock(original)) {
            original.setCatalog(catalog);
        }
    }

    @Override
    public String getCatalog() throws SQLException {
        // Read between a metadata call's switch and its switch back, the driver would answer the object's database
        Connection original = getOriginal();
        synchronized (getConnectionLock(original)) {
            return original.getCatalog();
        }
    }

    @NotNull
    private static Object getConnectionLock(@NotNull Connection connection) {
        return CONNECTION_LOCKS.computeIfAbsent(connection, c -> new Object());
    }
}
