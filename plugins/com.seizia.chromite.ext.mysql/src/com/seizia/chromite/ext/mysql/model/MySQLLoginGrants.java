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
package com.seizia.chromite.ext.mysql.model;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What the login may see of a table, from its own grants.
 * <p>
 * 설계: information_schema는 권한이 없는 열을 말없이 뺀다. 빠진 것은 없는 것과 구별되지 않아 Schema Compare가 대상의 열, 키, CHECK를 지웠다. 어느 테이블이 그런지는 권한만
 * 알려 주므로 {@code SHOW GRANTS}를 연결마다 한 번 읽는다. 두 서버 모두 활성 역할의 권한까지 준다. MariaDB의 {@code SHOW GRANTS FOR CURRENT_USER}는 역할을 빼므로 쓰지
 * 않는다. 권한으로 설명되지 않는 테이블은 열이 빠졌을 수 있는 것으로 본다.
 * <p>
 * 권한의 글은 로그에 쓰지 않는다. MariaDB는 거기에 암호의 해시를 넣는다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 처음 만듦 (작업 1370, docs/chromite/unread-table-parts.md "권한으로 가려진 열과 CHECK")
 */
final class MySQLLoginGrants {
    private static final Log log = Log.getLog(MySQLLoginGrants.class);

    /** The privileges with which the servers list a column */
    private static final Set<String> COLUMN_PRIVILEGES = Set.of("ALL", "ALL PRIVILEGES", "SELECT", "INSERT", "UPDATE", "REFERENCES");
    private static final String ANY = "*";

    enum Access {
        /** All columns, from a privilege on the database or on everything */
        DATABASE,
        /** All columns, from a privilege on the table */
        TABLE,
        /** Some columns, or the grants don't explain why the login sees the table */
        UNKNOWN
    }

    /**
     * @param allColumns whether it is for a privilege on whole tables that shows their columns
     */
    private record Grant(boolean grant, @NotNull String schema, @NotNull String table, boolean allColumns) {
    }

    private final List<Grant> grants;
    // What to answer when there are no grants to look at
    private final Access noGrants;

    private MySQLLoginGrants(@NotNull List<Grant> grants, @NotNull Access noGrants) {
        this.grants = grants;
        this.noGrants = noGrants;
    }

    @NotNull
    static MySQLLoginGrants read(@NotNull JDBCSession session) {
        List<String> rows = new ArrayList<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW GRANTS");
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                String row = JDBCUtils.safeGetString(dbResult, 1);
                if (row != null) {
                    rows.add(row);
                }
            }
        } catch (SQLException e) {
            log.debug("Error reading the grants of the login", e);
            // With --skip-grant-tables the server hides nothing
            return new MySQLLoginGrants(List.of(),
                e.getErrorCode() == MySQLConstants.ER_OPTION_PREVENTS_STATEMENT ? Access.DATABASE : Access.UNKNOWN);
        }
        return parse(rows);
    }

    @NotNull
    static MySQLLoginGrants parse(@NotNull List<String> rows) {
        List<Grant> grants = new ArrayList<>();
        boolean known = false;
        for (String row : rows) {
            RowReader reader = new RowReader(row);
            known |= reader.isGrant();
            Grant grant = reader.read();
            if (grant != null) {
                grants.add(grant);
            }
        }
        // MySQL and MariaDB have a GRANT for every login. Another server with their protocol (StarRocks) answers in its own way
        return new MySQLLoginGrants(grants, known ? Access.UNKNOWN : Access.DATABASE);
    }

    @NotNull
    Access getAccess(@NotNull String schema, @NotNull String table, boolean ignoreCase) {
        if (grants.isEmpty()) {
            return noGrants;
        }
        boolean onAll = false;
        boolean onSchema = false;
        boolean onSchemaOther = false;
        boolean onPattern = false;
        boolean onPatternOther = false;
        boolean onTable = false;
        boolean onColumns = false;
        for (Grant grant : grants) {
            boolean all = grant.schema.equals(ANY);
            boolean same = !all && equal(grant.schema, schema, ignoreCase);
            boolean ofTable = !grant.table.equals(ANY);
            if (ofTable ? !same || !equal(grant.table, table, ignoreCase) : !all && !same && !matches(grant.schema, schema, ignoreCase)) {
                continue;
            }
            if (!grant.grant) {
                if (grant.allColumns || ofTable) {
                    return Access.UNKNOWN;
                }
            } else if (ofTable) {
                onTable |= grant.allColumns;
                onColumns |= !grant.allColumns;
            } else if (all) {
                onAll |= grant.allColumns;
            } else if (same) {
                onSchema |= grant.allColumns;
                onSchemaOther |= !grant.allColumns;
            } else {
                onPattern |= grant.allColumns;
                onPatternOther |= !grant.allColumns;
            }
        }
        // Of several patterns the server takes one, and with partial_revokes a pattern is a plain name: then the login sees the
        // table by a grant on the table itself
        if (onAll || onSchema || onPattern && !onPatternOther && !onSchemaOther && !onTable && !onColumns) {
            return Access.DATABASE;
        }
        return onTable ? Access.TABLE : Access.UNKNOWN;
    }

    private static boolean equal(@NotNull String name, @NotNull String other, boolean ignoreCase) {
        return ignoreCase ? name.equalsIgnoreCase(other) : name.equals(other);
    }

    /**
     * Whether the name matches the pattern of a grant on a database: {@code %}, {@code _}, and {@code \} before one that is meant as it is.
     */
    private static boolean matches(@NotNull String pattern, @NotNull String name, boolean ignoreCase) {
        int patternPos = 0;
        int namePos = 0;
        int anyPos = -1;
        int anyNamePos = 0;
        while (namePos < name.length()) {
            char expected = patternPos < pattern.length() ? pattern.charAt(patternPos) : 0;
            if (expected == '%') {
                anyPos = ++patternPos;
                anyNamePos = namePos;
                continue;
            }
            boolean escaped = expected == '\\' && patternPos + 1 < pattern.length();
            if (escaped) {
                expected = pattern.charAt(patternPos + 1);
            }
            if (patternPos < pattern.length() && (expected == '_' && !escaped
                || equal(String.valueOf(expected), String.valueOf(name.charAt(namePos)), ignoreCase))) {
                patternPos += escaped ? 2 : 1;
                namePos++;
            } else if (anyPos >= 0) {
                patternPos = anyPos;
                namePos = ++anyNamePos;
            } else {
                return false;
            }
        }
        while (patternPos < pattern.length() && pattern.charAt(patternPos) == '%') {
            patternPos++;
        }
        return patternPos == pattern.length();
    }

    /**
     * Reads a row such as <code>GRANT SELECT (`a`, `b`), DELETE ON `db`.`t` TO `u`@`%`</code>. By hand, since a column may have any name.
     */
    private static final class RowReader {
        private final String row;
        private int pos;

        RowReader(@NotNull String row) {
            this.row = row;
        }

        boolean isGrant() {
            return row.startsWith("GRANT ");
        }

        /**
         * @return null for what is not on tables: a role, a routine, a proxy
         */
        @Nullable
        Grant read() {
            // MariaDB 13 takes privileges away with DENY
            if (!isGrant() && !row.startsWith("REVOKE ") && !row.startsWith("DENY ")) {
                return null;
            }
            pos = row.indexOf(' ') + 1;
            boolean allColumns = false;
            StringBuilder privilege = new StringBuilder();
            while (true) {
                if (pos >= row.length()) {
                    return null;
                }
                char c = row.charAt(pos);
                if (c == '(') {
                    // Of these columns only
                    skipColumns();
                    privilege.setLength(0);
                } else if (c == '`' || c == '"' || c == '\'') {
                    readName();
                } else if (c == ',' || row.startsWith(" ON ", pos)) {
                    allColumns |= COLUMN_PRIVILEGES.contains(privilege.toString().trim());
                    privilege.setLength(0);
                    if (c != ',') {
                        pos += " ON ".length();
                        break;
                    }
                    pos++;
                } else {
                    privilege.append(c);
                    pos++;
                }
            }
            String schema = readName();
            if (pos >= row.length() || row.charAt(pos) != '.') {
                // The kind of a routine, or the user of a proxy
                return null;
            }
            pos++;
            return new Grant(isGrant(), schema, readName(), allColumns);
        }

        private void skipColumns() {
            while (pos < row.length() && row.charAt(pos) != ')') {
                if (row.charAt(pos) == '`' || row.charAt(pos) == '"') {
                    readName();
                } else {
                    pos++;
                }
            }
            pos++;
        }

        @NotNull
        private String readName() {
            StringBuilder name = new StringBuilder();
            char quote = pos < row.length() ? row.charAt(pos) : 0;
            if (quote == '`' || quote == '"' || quote == '\'') {
                for (pos++; pos < row.length(); pos++) {
                    if (row.charAt(pos) == quote) {
                        pos++;
                        if (pos >= row.length() || row.charAt(pos) != quote) {
                            break;
                        }
                    }
                    name.append(row.charAt(pos));
                }
            } else {
                while (pos < row.length() && row.charAt(pos) != '.' && row.charAt(pos) != ' ') {
                    name.append(row.charAt(pos++));
                }
            }
            return name.toString();
        }
    }
}
