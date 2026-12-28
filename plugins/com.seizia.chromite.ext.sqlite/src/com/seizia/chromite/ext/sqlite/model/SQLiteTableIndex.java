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
package com.seizia.chromite.ext.sqlite.model;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.edit.SQLiteTableDefinition;
import com.seizia.chromite.ext.sqlite.internal.SQLiteMessages;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * SQLite index
 *
 * 설계: pragma는 인덱스의 열과 방향만 알려 주고 부분 인덱스의 조건({@code WHERE})과 식은 알려 주지 않는다. 그래서 SQLite가 저장한
 * CREATE INDEX 글을 읽는다. 묻는 때에 테이블의 모든 인덱스의 글을 한 번에 읽는다. 키 때문에 SQLite가 만든 인덱스에는 글이 없다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성: 스키마 비교가 부분 인덱스를 조건 없이, 식과 열이 섞인 인덱스를 식 없이 만들었다 (작업 1029,
 *   docs/chromite/schema-compare.md "인덱스의 조건")
 */
public class SQLiteTableIndex extends GenericTableIndex implements DBPScriptObject {

    private static final Log log = Log.getLog(SQLiteTableIndex.class);

    // Null until it is read, empty for an index that SQLite made for a key
    @Nullable
    private String definitionText;
    @Nullable
    private SQLiteTableDefinition.Index definition;

    public SQLiteTableIndex(
        @NotNull GenericTableBase table,
        boolean nonUnique,
        @Nullable String qualifier,
        long cardinality,
        @Nullable String indexName,
        @NotNull DBSIndexType indexType,
        boolean persisted
    ) {
        super(table, nonUnique, qualifier, cardinality, indexName, indexType, persisted);
    }

    @Nullable
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            definitionText = null;
        }
        readDefinition(monitor);
        return definitionText != null && definitionText.isEmpty()
            ? SQLUtils.generateCommentLine(getDataSource(), NLS.bind(SQLiteMessages.index_of_key, getName())) : definitionText;
    }

    /**
     * The condition of a partial index, null for an index of all rows.
     */
    @Nullable
    @Property(hidden = true)
    public String getPredicateExpression(@NotNull DBRProgressMonitor monitor) throws DBException {
        readDefinition(monitor);
        return definition == null ? null : definition.condition();
    }

    /**
     * The columns and expressions of the index with the collation and direction it writes, null when they are not known.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getKeyParts(@NotNull DBRProgressMonitor monitor) throws DBException {
        readDefinition(monitor);
        return definition == null ? null : definition.parts();
    }

    /**
     * For each of {@link #getKeyParts} whether it is an expression and not a column's name.
     */
    @Nullable
    @Property(hidden = true)
    public List<Boolean> getKeyExpressions(@NotNull DBRProgressMonitor monitor) throws DBException {
        readDefinition(monitor);
        return definition == null ? null : definition.expressions();
    }

    private void readDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (definitionText != null || !isPersisted()) {
            return;
        }
        Map<String, String> texts = SQLiteUtils.readIndexDefinitions(monitor, getTable());
        for (GenericTableIndex index : CommonUtils.safeCollection(getTable().getIndexes(monitor))) {
            if (index instanceof SQLiteTableIndex sqliteIndex && texts.containsKey(index.getName())) {
                sqliteIndex.setDefinition(texts.get(index.getName()));
            }
        }
        if (!texts.containsKey(getName())) {
            throw new DBException("Index " + getName() + " definition not found");
        }
        setDefinition(texts.get(getName()));
    }

    private void setDefinition(@NotNull String text) {
        definitionText = text;
        definition = text.isEmpty() ? null : SQLiteTableDefinition.parseIndex(text);
        if (definition == null && !text.isEmpty()) {
            log.warn("The stored definition of index '" + getName() + "' is not understood");
        }
    }
}
