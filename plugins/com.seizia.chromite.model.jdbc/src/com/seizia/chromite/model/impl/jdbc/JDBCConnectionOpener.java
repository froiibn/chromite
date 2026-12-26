/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.impl.jdbc;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.access.DBAAuthSubjectCredentials;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableWithProgress;

import javax.security.auth.Subject;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.security.PrivilegedExceptionAction;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.util.Properties;

/**
 * Opens a JDBC connection, on the caller's thread or in a job the caller waits for with a timeout.
 *
 * 변경 이력:
 * - 2026-12-27 {@link #discard}: 쓰이지 않을 연결을 닫음, 시간 초과 뒤에 늦게 열린 것도 (작업 790,
 *   docs/chromite/connection-lifecycle.md "열다가 실패한 연결")
 */
class JDBCConnectionOpener implements DBRRunnableWithProgress, PrivilegedExceptionAction<Connection> {
    //private static final Log log = Log.getLog(JDBCConnectionOpener.class);

    private final JDBCDataSource dataSource;
    private final DBPDriver driver;
    private final Driver driverInstance;
    private final String url;
    private final Properties connectProps;
    private final Object authResult;
    private Connection connection;
    private Throwable error;
    @Nullable
    private String discardedPurpose;

    public JDBCConnectionOpener(
        @NotNull JDBCDataSource dataSource,
        @NotNull DBPDriver driver,
        @Nullable Driver driverInstance,
        @NotNull String url,
        @NotNull Properties connectProps,
        @Nullable Object authResult
    ) {
        this.dataSource = dataSource;
        this.driver = driver;
        this.driverInstance = driverInstance;
        this.url = url;
        this.connectProps = connectProps;
        this.authResult = authResult;
    }

    public Connection getConnection() {
        return connection;
    }

    public Throwable getError() {
        return error;
    }

    /**
     * Closes the connection because nobody will use it, also one that the driver opens only later (open timeout: the task
     * goes on after its caller gave up).
     */
    void discard(@NotNull String purpose) {
        synchronized (this) {
            discardedPurpose = purpose;
            if (connection == null) {
                return;
            }
        }
        dataSource.closeConnection(connection, purpose, false);
    }

    @Override
    public void run(DBRProgressMonitor monitor1) throws InvocationTargetException, InterruptedException {
        try {
            // Use PrivilegedAction in case we have explicit subject
            // Otherwise just open connection directly
            Connection jdbcConnection = null;
            boolean connected = false;
            if (authResult instanceof DBAAuthSubjectCredentials sc) {
                Subject authSubject = sc.getAuthSubject();
                if (authSubject != null) {
                    jdbcConnection = Subject.doAs(authSubject, this);
                    connected = true;
                }
            }
            if (!connected) {
                jdbcConnection = this.run();
            }
            String unusedPurpose;
            synchronized (this) {
                connection = jdbcConnection;
                unusedPurpose = discardedPurpose;
            }
            if (unusedPurpose != null && jdbcConnection != null) {
                dataSource.closeConnection(jdbcConnection, unusedPurpose, false);
            }
        } catch (Throwable e) {
            error = e;
        }
    }

    @Override
    public Connection run() throws Exception {
        // Set context class loaded to driver class loader
        ClassLoader originalClassLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(driver.getDriverLoader(dataSource.getContainer()).getClassLoader());
        try {
            // Reset DriverManager cache
            try {
                Field driversInitializedField = DriverManager.class.getDeclaredField("driversInitialized");
                driversInitializedField.setAccessible(true);
                driversInitializedField.set(null, false);
            } catch (Throwable e) {
                // Just ignore it
            }
            // Open connection
            if (driverInstance == null) {
                return DriverManager.getConnection(url, connectProps);
            } else {
                return driverInstance.connect(url, connectProps);
            }
        } finally {
            Thread.currentThread().setContextClassLoader(originalClassLoader);
        }
    }
}
