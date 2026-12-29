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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Names for the indexes that a script makes in a database of another product, where index names are unique in the schema.
 *
 * 설계: MySQL, MariaDB, SQL Server는 인덱스 이름이 테이블 안에서만 하나면 되지만 PostgreSQL, Oracle, SQLite 같은 DB는 스키마에서 하나여야 하고,
 * Oracle이 아니면 테이블·뷰·시퀀스와도 이름을 나눠 쓴다. 원본 이름이 원본 스키마 안에서 겹치면 겹치는 인덱스 모두가 {@code <테이블>_<인덱스>}를
 * 받는다. 첫 번째에만 원래 이름을 주면 이름이 고른 항목과 순서에 따라 달라져 다음 비교에서 짝을 잃는다. 그래서 이름은 원본 스키마 전체로만 정하고
 * ({@link #getName}), 대상에 이미 있는 이름은 만들 때 피한다({@link #getNewName}). 길이를 넘는 이름은 잘라 해시를 붙인다. 해시는 원본의
 * 테이블·인덱스 이름만으로 만들어 언제 어디서 만들어도 같다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1059, docs/chromite/schema-compare.md "다른 종류의 DB의 인덱스 이름")
 */
final class SchemaIndexNames {

    private static final Log log = Log.getLog(SchemaIndexNames.class);

    /**
     * How many names {@link #getMadeNames} gives.
     */
    static final int MADE_NAMES = 3;

    private static final char SEPARATOR = '_';
    /**
     * The separator and the hash at the end of a name that was cut.
     */
    private static final int HASH_LENGTH = 9;

    /**
     * The names an index can get, the wanted one first.
     */
    private record Candidates(@NotNull String own, @NotNull String derived, @NotNull String hashed) {
    }

    private final DBSObjectContainer target;
    private final boolean ignoreCase;
    /**
     * Whether an index can't have the name of a table, view or sequence of its schema.
     */
    private final boolean sharedWithTables;
    /**
     * The longest name in bytes, 0 when the driver knows no limit.
     */
    private final int maxLength;
    private final Collection<? extends DBSObject> targetTables;
    private final Collection<? extends DBSObject> targetObjects;
    private final Map<String, Candidates> candidates = new HashMap<>();
    /**
     * The name of each source index by {@link #getKey}, from the source schema alone.
     */
    private final Map<String, String> names = new HashMap<>();
    /**
     * These names, and those that more than one index would get from its table.
     */
    private final Set<String> assignedNames = new HashSet<>();
    /**
     * The names of the target, read when the first index is made.
     */
    @Nullable
    private Set<String> targetNames;

    /**
     * @param sourceTables  all tables of the source, also those that aren't compared
     * @param sourceObjects its other objects that share their names with tables
     * @param targetTables  all tables of the target
     * @param targetObjects its other objects that share their names with tables
     */
    SchemaIndexNames(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer target,
        @NotNull Collection<? extends DBSObject> sourceTables,
        @NotNull Collection<? extends DBSObject> sourceObjects,
        @NotNull Collection<? extends DBSObject> targetTables,
        @NotNull Collection<? extends DBSObject> targetObjects
    ) throws DBException {
        this.target = target;
        this.targetTables = targetTables;
        this.targetObjects = targetObjects;
        SQLDialect dialect = target.getDataSource().getSQLDialect();
        this.ignoreCase = dialect.useCaseInsensitiveNameLookup() || SchemaScriptGenerator.DIALECT_SQLITE.equals(dialect.getDialectId());
        this.sharedWithTables = !SchemaScriptGenerator.DIALECT_ORACLE.equals(dialect.getDialectId());
        this.maxLength = readMaxLength(monitor, target);
        assignNames(monitor, sourceTables, sourceObjects);
    }

    /**
     * Whether index names of this database are unique in the schema, not in the table only.
     */
    static boolean isUniqueInSchema(@NotNull DBSObjectContainer container) {
        String dialect = container.getDataSource().getSQLDialect().getDialectId();
        return !SchemaScriptGenerator.DIALECT_MYSQL.equals(dialect) && !SchemaScriptGenerator.DIALECT_SQLSERVER.equals(dialect);
    }

    /**
     * JDBC has no limit for index names. Those of tables are the same in the databases that this is for.
     */
    private static int readMaxLength(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer target) throws DBException {
        try (DBCSession session = DBUtils.openMetaSession(monitor, target, "Read the longest name")) {
            int length = session instanceof JDBCSession jdbcSession ? jdbcSession.getMetaData().getMaxTableNameLength() : 0;
            return length > HASH_LENGTH ? length : 0;
        } catch (SQLException e) {
            log.debug("The driver doesn't tell the longest name", e); //$NON-NLS-1$
            return 0;
        }
    }

    private void assignNames(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Collection<? extends DBSObject> sourceTables,
        @NotNull Collection<? extends DBSObject> sourceObjects
    ) throws DBException {
        Set<String> reserved = new HashSet<>();
        if (sharedWithTables) {
            sourceTables.forEach(table -> reserved.add(fold(getTargetName(table.getName()))));
            sourceObjects.forEach(object -> reserved.add(fold(getTargetName(object.getName()))));
        }
        Map<String, Integer> ownNames = new HashMap<>();
        Map<String, Integer> derivedNames = new HashMap<>();
        for (DBSObject object : sourceTables) {
            if (!(object instanceof DBSEntity table) || !(object instanceof DBSTable rdbTable)) {
                continue;
            }
            try {
                for (DBSTableIndex index : SchemaComparer.getIndexes(monitor, table, rdbTable, false)) {
                    Candidates found = getCandidates(table, index);
                    candidates.put(getKey(table, index), found);
                    ownNames.merge(fold(found.own()), 1, Integer::sum);
                    derivedNames.merge(fold(found.derived()), 1, Integer::sum);
                }
                if (SchemaScriptGenerator.DIALECT_POSTGRESQL.equals(target.getDataSource().getSQLDialect().getDialectId())) {
                    addKeyNames(monitor, table, reserved);
                }
            } catch (DBException e) {
                // The comparison of the table reads them again and holds it
                SchemaComparer.checkRefused(monitor, e, table);
            }
        }
        derivedNames.forEach((name, count) -> {
            if (count > 1) {
                assignedNames.add(name);
            }
        });
        candidates.forEach((key, found) -> {
            String name;
            if (isFitting(found.own()) && ownNames.get(fold(found.own())) == 1 && !reserved.contains(fold(found.own()))) {
                name = found.own();
            } else if (isFitting(found.derived()) && derivedNames.get(fold(found.derived())) == 1
                && !ownNames.containsKey(fold(found.derived())) && !reserved.contains(fold(found.derived()))) {
                name = found.derived();
            } else {
                name = found.hashed();
            }
            names.put(key, name);
            assignedNames.add(fold(name));
        });
    }

    /**
     * The names that PostgreSQL gives to the keys of a new table, whose indexes are made before the others.
     */
    private void addKeyNames(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table, @NotNull Set<String> reserved)
        throws DBException {
        if (SchemaComparer.getPrimaryKey(monitor, table) != null) {
            reserved.add(fold(getTargetName(table.getName()) + "_pkey")); //$NON-NLS-1$
        }
        for (DBSEntityConstraint key : SchemaComparer.getUniqueKeys(monitor, table)) {
            StringBuilder name = new StringBuilder(getTargetName(table.getName()));
            SchemaComparer.getColumnNames(monitor, key).forEach(column -> name.append(SEPARATOR).append(getTargetName(column)));
            reserved.add(fold(name + "_key")); //$NON-NLS-1$
        }
    }

    /**
     * The name for a source index as the source schema alone decides it.
     */
    @NotNull
    String getName(@NotNull DBSEntity sourceTable, @NotNull DBSTableIndex index) {
        String name = names.get(getKey(sourceTable, index));
        if (name != null) {
            return name;
        }
        Candidates found = getCandidates(sourceTable, index);
        return isFitting(found.own()) ? found.own() : found.hashed();
    }

    /**
     * The other names that a script can have given to a source index, for finding it again: what decides between them can
     * have changed since then.
     */
    @NotNull
    List<String> getMadeNames(@NotNull DBSEntity sourceTable, @NotNull DBSTableIndex index) {
        Candidates found = getCandidates(sourceTable, index);
        return List.of(getName(sourceTable, index), found.derived(), found.hashed());
    }

    /**
     * The name to make a source index with: {@link #getName}, or a longer one if something of the target has it. An index
     * that the script drops counts too, so that the name doesn't depend on what is selected.
     */
    @NotNull
    String getNewName(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity sourceTable, @NotNull DBSTableIndex index) throws DBException {
        if (targetNames == null) {
            targetNames = readTargetNames(monitor);
        }
        String name = getName(sourceTable, index);
        if (!targetNames.contains(fold(name))) {
            return name;
        }
        Candidates found = getCandidates(sourceTable, index);
        if (isFitting(found.derived()) && isFree(found.derived())) {
            return found.derived();
        }
        name = found.hashed();
        for (int i = 2; !isFree(name); i++) {
            String suffix = String.valueOf(SEPARATOR) + i;
            name = cut(found.hashed(), suffix.length()) + suffix;
        }
        return name;
    }

    private boolean isFree(@NotNull String name) {
        return !targetNames.contains(fold(name)) && !assignedNames.contains(fold(name));
    }

    @NotNull
    private Set<String> readTargetNames(@NotNull DBRProgressMonitor monitor) throws DBException {
        Set<String> found = new HashSet<>();
        if (sharedWithTables) {
            targetTables.forEach(table -> found.add(fold(table.getName())));
            targetObjects.forEach(object -> found.add(fold(object.getName())));
        }
        for (DBSObject table : targetTables) {
            SchemaCompareSide.checkCanceled(monitor);
            if (table instanceof DBSTable rdbTable) {
                try {
                    // Also those of keys
                    Collection<? extends DBSTableIndex> indexes = rdbTable.getIndexes(monitor);
                    CommonUtils.safeCollection(indexes).forEach(index -> found.add(fold(index.getName())));
                } catch (DBException e) {
                    // The server refuses a name that is taken after all
                    SchemaComparer.checkRefused(monitor, e, table);
                }
            }
        }
        return found;
    }

    @NotNull
    private Candidates getCandidates(@NotNull DBSEntity table, @NotNull DBSTableIndex index) {
        String key = getKey(table, index);
        Candidates found = candidates.get(key);
        if (found == null) {
            String derived = getTargetName(table.getName() + SEPARATOR + index.getName());
            CRC32 hash = new CRC32();
            hash.update(key.getBytes(StandardCharsets.UTF_8));
            String suffix = SEPARATOR + String.format(Locale.ROOT, "%08x", hash.getValue()); //$NON-NLS-1$
            // The whole name is transformed once more, for the case of the hash
            found = new Candidates(getTargetName(index.getName()), derived, getTargetName(cut(derived, suffix.length()) + suffix));
        }
        return found;
    }

    /**
     * A table and an index by the names of the source, in which a zero character can't be.
     */
    @NotNull
    private static String getKey(@NotNull DBSEntity table, @NotNull DBSTableIndex index) {
        return table.getName() + '\0' + index.getName();
    }

    @NotNull
    private String getTargetName(@NotNull String name) {
        return DBObjectNameCaseTransformer.transformName(target.getDataSource(), name);
    }

    @NotNull
    private String fold(@NotNull String name) {
        return ignoreCase ? name.toLowerCase(Locale.ROOT) : name;
    }

    private boolean isFitting(@NotNull String name) {
        return maxLength == 0 || getLength(name) <= maxLength;
    }

    /**
     * PostgreSQL and Oracle count the bytes. A name in bytes is never shorter than in characters.
     */
    private static int getLength(@NotNull String name) {
        return name.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * The beginning of the name that leaves room for the suffix, without half a character at its end.
     */
    @NotNull
    private String cut(@NotNull String name, int suffixLength) {
        String result = name;
        while (maxLength > 0 && getLength(result) > maxLength - suffixLength) {
            result = result.substring(0, result.offsetByCodePoints(result.length(), -1));
        }
        return result;
    }
}
