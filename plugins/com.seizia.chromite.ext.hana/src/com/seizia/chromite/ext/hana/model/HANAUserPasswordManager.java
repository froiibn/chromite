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
package com.seizia.chromite.ext.hana.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.utils.CommonUtils;
import java.sql.SQLException;
import java.util.Locale;

/**
 * Changes the password of the connected HANA user ({@code ALTER USER … PASSWORD …}).
 *
 * 설계: 새 암호는 {@link #quotePassword}로 늘 큰따옴표로 감싸고 안의 큰따옴표를 두 번 쓴다(HANA의 구분 식별자). 식별자용
 * {@code DBUtils.getQuotedIdentifier}는 이미 따옴표로 싸인 글을 그대로 두어 {@code "abc"}를 친 사용자의 암호가 {@code abc}가 됐다.
 * 만료된 암호 바꾸기({@link HANADataSource})도 같은 함수를 쓴다. 문장은 쿼리 관리자 기록에서 뺀다.
 *
 * 변경 이력:
 * - 2026-11-08 암호를 식별자가 아니라 암호로 따옴표 처리 (docs/chromite/password-handling.md)
 * - 2026-12-30 Chromite: 사용자 이름을 필요하면 따옴표로 쌈 (작업 1344, docs/chromite/quoted-names.md)
 */
public class HANAUserPasswordManager implements DBAUserPasswordManager {

    private HANADataSource dataSource;

    public HANAUserPasswordManager(HANADataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void changeUserPassword(@NotNull DBRProgressMonitor monitor, @NotNull String userName, @NotNull String newPassword, @NotNull String oldPassword) throws DBException {
        dataSource.validateUserPassword(monitor, userName, oldPassword);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Change user password")) {
            session.enableLogging(false);
            JDBCUtils.executeSQL(session, "ALTER USER " + quoteUserName(dataSource, userName) + " PASSWORD " + quotePassword(CommonUtils.notEmpty(newPassword)));
        } catch (SQLException e) {
            throw new DBCException("Error changing user password", e);
        }
    }

    /**
     * The user name of the connection in a statement. It is what the user typed: in quotes, or without them and then in any
     * case, so the case alone is no reason for quotes. Quotes that are needed for another reason (SYSTEM is a reserved word of
     * the dialect) get the name in upper case, as the server reads a name without quotes.
     */
    @NotNull
    static String quoteUserName(@NotNull HANADataSource dataSource, @NotNull String userName) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (dialect.isQuotedIdentifier(userName)) {
            return dialect.getQuotedIdentifier(dialect.getUnquotedIdentifier(userName), true, true);
        }
        String quoted = dialect.getQuotedIdentifier(userName, false, false);
        return quoted.equals(userName) ? userName : quoted.toUpperCase(Locale.ENGLISH);
    }

    /**
     * A password as {@code ALTER USER … PASSWORD} takes it: always in double quotes with inner double quotes doubled,
     * so every character is kept as typed.
     */
    @NotNull
    static String quotePassword(@NotNull String password) {
        return "\"" + password.replace("\"", "\"\"") + "\"";
    }
}
