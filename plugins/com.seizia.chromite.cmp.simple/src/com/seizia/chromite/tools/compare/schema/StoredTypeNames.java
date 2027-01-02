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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.utils.CommonUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The names under which a server keeps the types it is given.
 * <p>
 * 설계: 서버는 받은 형식을 자기 이름으로 바꿔 저장한다(Oracle INTEGER는 NUMBER(38,0), MySQL BOOLEAN은 tinyint(1)). 글로만 비교하면 스크립트를 실행한 뒤에도
 * 같은 차이가 다시 나온다. 형식을 만드는 쪽의 이름을 서버의 이름에 맞추지 않은 까닭은, 그 이름이 데이터 옮기기와 디자이너의 문장에도 쓰이기 때문이다.
 * <p>
 * 어느 방향으로든 값을 잃지 않는 쌍만 같게 본다. tinyint(1)은 tinyint와 다르다: 드라이버가 앞의 것만 참·거짓으로 읽는다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1134, docs/chromite/schema-compare.md "서버가 바꿔 저장하는 형식 이름")
 * - 2027-01-02 Oracle의 DOUBLE PRECISION과 FLOAT, SQLite에서 길이가 한쪽에만 있는 형식을 같게 봄 (작업 1045, 같은 절)
 */
final class StoredTypeNames {

    private static final String DIALECT_POSTGRESQL = "postgresql"; //$NON-NLS-1$
    private static final String DIALECT_TIDB = "tidb"; //$NON-NLS-1$

    // Without spaces and in lower case, as SchemaComparer.normalizeType gives them
    private static final Pattern NUMBER = Pattern.compile("(?:numeric|number)\\((\\d+)(?:,(-?\\d+))?\\)"); //$NON-NLS-1$
    private static final Pattern INTEGER_WITH_WIDTH =
        Pattern.compile("(tinyint|smallint|mediumint|int|bigint|year)(?:\\((\\d+)\\))?(unsigned)?"); //$NON-NLS-1$
    private static final Pattern TIME_WITH_DIGITS = Pattern.compile("(datetime2|datetimeoffset|time)(?:\\((\\d)\\))?"); //$NON-NLS-1$
    private static final String ORACLE_INTEGER = "number(38,0)"; //$NON-NLS-1$
    // Both are FLOAT(126)
    private static final String ORACLE_DOUBLE = "doubleprecision"; //$NON-NLS-1$
    private static final String ORACLE_FLOAT = "float"; //$NON-NLS-1$
    private static final String MYSQL_BOOLEAN = "tinyint(1)"; //$NON-NLS-1$
    private static final String MYSQL_YEAR = "year"; //$NON-NLS-1$
    private static final String YEAR_WIDTH = "4"; //$NON-NLS-1$
    private static final String TYPE_DATE = "DATE"; //$NON-NLS-1$
    private static final String SQLITE_NUMBER = "numeric"; //$NON-NLS-1$

    private StoredTypeNames() {
    }

    /**
     * Whether a new column of the source's type and the target's column have the same type.
     *
     * @param dialectId    of the target
     * @param sourceType   the type the source's column gets in the target
     * @param sourceColumn for the digits that a new column gets when its type has none
     */
    static boolean isSame(
        @NotNull String dialectId,
        @NotNull String sourceType,
        @NotNull String targetType,
        @NotNull DBSTypedObject sourceColumn
    ) {
        String source = SchemaComparer.normalizeType(sourceType);
        String target = SchemaComparer.normalizeType(targetType);
        return switch (dialectId) {
            case SchemaScriptGenerator.DIALECT_ORACLE -> getOracleName(source).equals(getOracleName(target));
            case DIALECT_POSTGRESQL -> getPostgreName(source).equals(getPostgreName(target));
            case SchemaScriptGenerator.DIALECT_MYSQL, DIALECT_TIDB -> isSameInMySQL(getMySQLName(source), getMySQLName(target));
            case SchemaScriptGenerator.DIALECT_SQLITE -> isSameNumberInSQLite(source, target) || isSameTextInSQLite(source, target);
            case SchemaScriptGenerator.DIALECT_SQLSERVER -> isSameTimeInSQLServer(source, target, sourceColumn);
            default -> false;
        };
    }

    @NotNull
    private static String getOracleName(@NotNull String type) {
        if (type.equals("integer") || type.equals("int") || type.equals("smallint") || type.equals("numeric")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            return ORACLE_INTEGER;
        }
        if (type.equals(ORACLE_DOUBLE)) {
            return ORACLE_FLOAT;
        }
        Matcher number = NUMBER.matcher(type);
        return number.matches() ? "number(" + number.group(1) + "," + CommonUtils.toString(number.group(2), "0") + ")" : type; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    @NotNull
    private static String getPostgreName(@NotNull String type) {
        Matcher number = NUMBER.matcher(type);
        return number.matches() && "0".equals(number.group(2)) ? "numeric(" + number.group(1) + ")" : type; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @NotNull
    private static String getMySQLName(@NotNull String type) {
        return switch (type) {
            case "bool", "boolean" -> MYSQL_BOOLEAN; //$NON-NLS-1$ //$NON-NLS-2$
            case "bit" -> "bit(1)"; //$NON-NLS-1$ //$NON-NLS-2$
            case "integer" -> "int"; //$NON-NLS-1$ //$NON-NLS-2$
            default -> type;
        };
    }

    /**
     * MariaDB and MySQL before 8.0.19 show a width for each integer, MySQL 8 none. It says how a client pads the number, not what
     * the column holds.
     */
    private static boolean isSameInMySQL(@NotNull String source, @NotNull String target) {
        if (source.equals(target)) {
            return true;
        }
        Matcher first = INTEGER_WITH_WIDTH.matcher(source);
        Matcher second = INTEGER_WITH_WIDTH.matcher(target);
        if (!first.matches() || !second.matches() || !first.group(1).equals(second.group(1))
            || (first.group(3) == null) != (second.group(3) == null) || (first.group(2) == null) == (second.group(2) == null)) {
            return false;
        }
        String width = first.group(2) == null ? second.group(2) : first.group(2);
        return first.group(1).equals(MYSQL_YEAR) ? width.equals(YEAR_WIDTH) : !(first.group(1) + "(" + width + ")").equals(MYSQL_BOOLEAN); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * SQLite keeps the digits in the table's text only: they limit no value, and the columns are read without them.
     */
    private static boolean isSameNumberInSQLite(@NotNull String source, @NotNull String target) {
        return source.equals(SQLITE_NUMBER) && NUMBER.matcher(target).matches()
            || target.equals(SQLITE_NUMBER) && NUMBER.matcher(source).matches();
    }

    /**
     * SQLite limits no length either. A type of another product may have its length in one of the two texts only: {@code TINYTEXT}.
     */
    private static boolean isSameTextInSQLite(@NotNull String source, @NotNull String target) {
        return source.contains("(") != target.contains("(") //$NON-NLS-1$ //$NON-NLS-2$
            && SQLUtils.stripColumnTypeModifiers(source).equals(SQLUtils.stripColumnTypeModifiers(target));
    }

    /**
     * Without digits a type has 7. The new column gets those of the source then, so a column with as many holds all its values.
     */
    private static boolean isSameTimeInSQLServer(@NotNull String source, @NotNull String target, @NotNull DBSTypedObject sourceColumn) {
        Matcher first = TIME_WITH_DIGITS.matcher(source);
        Matcher second = TIME_WITH_DIGITS.matcher(target);
        if (!first.matches() || !second.matches() || !first.group(1).equals(second.group(1))
            || (first.group(2) == null) == (second.group(2) == null)) {
            return false;
        }
        if (second.group(2) == null) {
            return true;
        }
        Integer digits = sourceColumn.getScale();
        // A driver may give 0 for digits it does not know. An Oracle DATE has seconds and no fraction
        boolean known = digits != null && (digits > 0 || digits == 0
            && (sourceColumn.getFullTypeName().contains("(0)") || TYPE_DATE.equalsIgnoreCase(sourceColumn.getTypeName()))); //$NON-NLS-1$
        return known && digits <= Integer.parseInt(second.group(2));
    }
}
