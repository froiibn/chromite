/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.sql.generator;

import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntity;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;

public class SQLGeneratorSimpleJoin extends SQLGenerator<DBSEntity> {
    @Override
    public void run(DBRProgressMonitor monitor) throws InvocationTargetException {
        StringBuilder sql = new StringBuilder(100);
        SQLDialect sqlDialect = objects.get(0).getDataSource().getSQLDialect();
        final List<String> aliases = new ArrayList<>();
        try {
            sql.append("SELECT ");
            for (int i = 0; i < objects.size(); i++) {
                if (i > 0) sql.append(", ");
                String alias = SQLUtils.generateEntityAlias(objects.get(i), s -> sqlDialect.getKeywordType(s) != null
                    || aliases.contains(s));
                sql.append(alias).append(".*");
                aliases.add(alias);
            }
            sql.append(getLineSeparator()).append("FROM ");
            for (int i = 0; i < objects.size(); i++) {
                if (i > 0) sql.append(", ");
                sql.append(getEntityName(objects.get(i))).append(" ").append(aliases.get(i));
            }
            sql.append(getLineSeparator()).append("WHERE ");
            boolean hasCond = false;
            for (int i = 1; i < objects.size(); i++) {
                boolean foundJoin = false;
                for (int k = 0; k < i; k++) {
                    String tableJoin = SQLUtils.generateTableJoin(
                        monitor, objects.get(k), aliases.get(k), objects.get(i), aliases.get(i));
                    if (tableJoin != null) {
                        sql.append(getLineSeparator()).append("\t");
                        if (hasCond) sql.append("AND ");
                        sql.append(tableJoin);
                        hasCond = true;
                        foundJoin = true;
                        break;
                    }
                }
                if (!foundJoin) {
                    appendCommentLine(sql, "Can't determine condition to join table " + DBUtils.getQuotedIdentifier(objects.get(i)));
                }
            }
        } catch (Exception e) {
            throw new InvocationTargetException(e);
        }
        result = formatIfApplicable(objects.getFirst().getDataSource(), sql);
    }

    @Override
    public void generateSQL(DBRProgressMonitor monitor, StringBuilder sql, DBSEntity object) {
        // Do nothing for each individual table
    }
}
