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
package com.seizia.chromite.registry;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Takes the passwords out of a connection URL that is read from a file.
 *
 * 설계: 읽는 방법이 하나뿐인 URL만 남기고, 나머지는 드라이버 접두어만 남긴다(주소는 사용자가 다시 넣는다). 그래서 두 가지를 지킨다:
 * 비밀번호가 남지 않고, 원래 URL에서 호스트가 아닌 것이 호스트가 되지 않는다(사용자가 그 서버에 비밀번호를 넣게 된다).
 * 비밀번호에는 구분 글자가 들 수 있어, 구분 글자와 {@code @}가 섞이면 어디까지가 비밀번호인지 정하지 않고 버린다.
 * SQL Server와 파일 DB의 URL에는 호스트 앞의 사용자가 없어 매개 변수만 본다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 945, docs/chromite/connection-transfer.md "data-sources.json")
 */
final class UrlSecrets {

    /**
     * What is left of a URL that can be read in more than one way: the driver and, if it follows at once, the "//".
     */
    private static final Pattern PREFIX = Pattern.compile(
        "jdbc:[\\w+.-]+:(?:thin|oci8?):|(?:jdbc:[\\w+.-]+:(?:[\\w+.-]+:(?=//))?|[\\w+.-]+:(?=//))(?://)?", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    /**
     * Drivers of Oracle and of the databases that copy it: "user/password@host".
     */
    private static final Pattern ORACLE = Pattern.compile("jdbc:[^:]+:(?:thin|oci8?):", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern NO_USER = Pattern.compile(
        "jdbc:(?:(?:jtds:|microsoft:)?sqlserver://|(?:sqlite|duckdb|h2|hsqldb|derby|ucanaccess):)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    /**
     * "host:port:database:user:password:" with a user or a password.
     */
    private static final Pattern CUBRID_USER = Pattern.compile("jdbc:cubrid[^:]*:(?:[^:]*:){3}(?!::?(?:\\?|$)).+", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    /**
     * With one of these before the "@", the text may be a host with parameters as well as a user with a password.
     */
    private static final Pattern AMBIGUOUS = Pattern.compile("[?;/@&=,#()\\[\\]{}\\\\\"'\\s]"); //$NON-NLS-1$

    private UrlSecrets() {
    }

    @NotNull
    static String remove(@NotNull String url) {
        Matcher prefix = PREFIX.matcher(url);
        if (!prefix.lookingAt()) {
            return ""; //$NON-NLS-1$
        }
        String driver = prefix.group();
        String address = url.substring(prefix.end());
        boolean oracle = ORACLE.matcher(driver).matches();
        boolean noUser = NO_USER.matcher(driver).matches();
        if (CUBRID_USER.matcher(url).matches()) {
            address = null;
        } else if (!noUser) {
            address = removeUserPassword(address, oracle, driver.endsWith("//")); //$NON-NLS-1$
        } else if (driver.endsWith("//") && address.split(";", 2)[0].indexOf('@') >= 0) { //$NON-NLS-1$ //$NON-NLS-2$
            address = null;
        }
        if (address != null) {
            address = removeParameters(address, noUser);
        }
        return address != null ? driver + address : oracle ? driver + '@' : driver;
    }

    /**
     * Whether a part of an address has a parameter with the name of a secret.
     */
    static boolean hasSecretParameter(@NotNull String part) {
        return !part.equals(removeParameters(part, true));
    }

    /**
     * "user:password@host" (Oracle: "user/password@host") without the password; null if it can be read in another way.
     */
    @Nullable
    private static String removeUserPassword(@NotNull String address, boolean oracle, boolean authority) {
        int at = address.lastIndexOf('@');
        if (at < 0) {
            return oracle ? null : address;
        }
        String user = address.substring(0, at);
        int divider = user.indexOf(':');
        int slash = authority ? -1 : user.indexOf('/');
        if (divider < 0 || slash >= 0 && slash < divider) {
            divider = slash;
        }
        if (divider < 0) {
            return address;
        }
        if (AMBIGUOUS.matcher(user.substring(0, divider)).find() || AMBIGUOUS.matcher(user.substring(divider + 1)).find()) {
            return null;
        }
        return address.substring(0, divider) + address.substring(at);
    }

    /**
     * The address without its parameters that have the name of a secret; null if it is not clear where such a value ends.
     *
     * @param noUser an "@" in a value cannot be the one before the host
     */
    @Nullable
    private static String removeParameters(@NotNull String address, boolean noUser) {
        StringBuilder result = new StringBuilder(address.length());
        int copied = 0;
        for (int equals = address.indexOf('='); equals >= 0; equals = address.indexOf('=', Math.max(equals + 1, copied))) {
            int start = getNameStart(address, equals);
            if (!DataSourcesFileImport.isSecretName(address.substring(start, equals))) {
                continue;
            }
            char before = start == 0 ? 0 : address.charAt(start - 1);
            if (before != '?' && before != '&' && before != ';') {
                return null;
            }
            char separator = before == ';' ? ';' : '&';
            int end = address.indexOf(separator, equals);
            if (end < 0) {
                end = address.length();
            } else if (end + 1 < address.length()) {
                // A separator in the password itself is not followed by "name="
                int next = address.indexOf('=', end);
                if (next < 0 || getNameStart(address, next) != end + 1 || address.substring(end + 1, next).isBlank()) {
                    return null;
                }
            }
            String value = address.substring(equals + 1, end).trim();
            if (!noUser && value.indexOf('@') >= 0 || !value.isEmpty() && "{\"'".indexOf(value.charAt(0)) >= 0) { //$NON-NLS-1$
                return null;
            }
            result.append(address, copied, start);
            copied = Math.min(end + 1, address.length());
        }
        return result.append(address, copied, address.length()).toString();
    }

    /**
     * Where the name before "=" starts, with the spaces around it.
     */
    private static int getNameStart(@NotNull String address, int equals) {
        int start = equals;
        while (start > 0 && (Character.isLetterOrDigit(address.charAt(start - 1)) || "_-. ".indexOf(address.charAt(start - 1)) >= 0)) { //$NON-NLS-1$
            start--;
        }
        return start;
    }
}
