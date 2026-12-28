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
package com.seizia.chromite.tools.transfer.database;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.tools.transfer.DTConstants;
import com.seizia.chromite.tools.transfer.internal.DTActivator;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A source column as the mapping of its new target column reads it: with another length.
 * <p>
 * 설계: 새 열의 길이는 매핑의 것이다. 전에는 "최대 형식 길이" 설정을 원본 열의 모델에 썼다. 연결된 원본의 테이블 디자이너와 DDL이 짧아진 길이를 읽어, 그
 * 열을 다음에 고칠 때 Oracle의 열이 실제로 줄 수 있었다. 그래서 원본 열은 그대로 두고 길이만 다른 이 객체를 형식 매핑에 준다.
 * <p>
 * 설정의 기본값(32767)은 사용자가 고른 한계로 보지 않는다. 설정 화면이 다른 항목만 고쳐도 이 값을 함께 저장하므로, 저장되어 있다는 것으로는 알 수 없다.
 * <p>
 * 변경 이력:
 * - 2026-12-28 처음 만듦 (작업 1088, docs/chromite/swing-data-transfer.md "최대 형식 길이")
 */
public final class MappedSourceColumn implements DBSEntityAttribute {

    /** For {@link #getUserLimit}: the user set no limit */
    public static final long NO_LIMIT = Long.MAX_VALUE;

    private static final long NO_LENGTH = -1;
    // Its new tables get the source's type text as it is, from both MySQL and MariaDB
    private static final String MYSQL_DIALECT_ID = "mysql";

    private final DBSEntityAttribute column;
    private final long maxLength;

    private MappedSourceColumn(@NotNull DBSEntityAttribute column, long maxLength) {
        this.column = column;
        this.maxLength = maxLength;
    }

    /**
     * @return the longest type the user allows for new columns of the connection, {@link #NO_LIMIT} for the default setting
     */
    public static long getUserLimit(@Nullable DBPDataSource target) {
        DBPPreferenceStore store = target == null ? null : target.getContainer().getPreferenceStore();
        if (store == null || !store.contains(DTConstants.PREF_MAX_TYPE_LENGTH)) {
            store = DTActivator.getDefault().getPreferences();
        }
        int limit = store.getInt(DTConstants.PREF_MAX_TYPE_LENGTH);
        return limit <= 0 || limit == DTConstants.DEFAULT_MAX_TYPE_LENGTH ? NO_LIMIT : limit;
    }

    /**
     * The column itself, unless the new column must get another length. A column of a query result keeps its length.
     */
    @NotNull
    static DBSAttributeBase of(@NotNull DBSAttributeBase source, @NotNull DBPDataSource target) {
        if (!(source instanceof DBSEntityAttribute column) || !hasLength(column.getDataKind())) {
            return source;
        }
        long limit = getUserLimit(target);
        if (limit != NO_LIMIT) {
            return column.getMaxLength() > limit ? new MappedSourceColumn(column, limit) : source;
        }
        DBPDataSource sourceDataSource = column.getDataSource();
        if (column.getMaxLength() <= DTConstants.DEFAULT_MAX_TYPE_LENGTH ||
            target.getDataSourceFeature(DBPDataSource.FEATURE_MAX_STRING_LENGTH) instanceof Number ||
            sourceDataSource != null && sourceDataSource.getClass() == target.getClass()
        ) {
            return source;
        }
        // The target doesn't say how long its texts can be: its type for texts of any length, if it has one
        DBPDataTypeProvider typeProvider = DBUtils.getParentOfType(DBPDataTypeProvider.class, target);
        boolean longText = column.getDataKind() == DBPDataKind.STRING && typeProvider != null
            && DBStructUtils.findLongTextType(typeProvider) != null;
        return new MappedSourceColumn(column, longText ? NO_LENGTH : DTConstants.DEFAULT_MAX_TYPE_LENGTH);
    }

    private static boolean hasLength(@NotNull DBPDataKind dataKind) {
        return dataKind == DBPDataKind.STRING || dataKind == DBPDataKind.BINARY || dataKind == DBPDataKind.CONTENT;
    }

    @Override
    public long getMaxLength() {
        return maxLength;
    }

    /**
     * The text of the source's type with the other length in the place of its own, so that all else it says stays
     * ({@code VARCHAR2(4000 CHAR)}).
     */
    @NotNull
    @Override
    public String getFullTypeName() {
        String fullTypeName = column.getFullTypeName();
        DBPDataSource dataSource = column.getDataSource();
        if (maxLength == NO_LENGTH || dataSource != null && MYSQL_DIALECT_ID.equals(dataSource.getSQLDialect().getDialectId())) {
            return fullTypeName;
        }
        Matcher length = Pattern.compile("\\(\\s*" + column.getMaxLength() + "\\b").matcher(fullTypeName);
        return length.find() ? length.replaceFirst("(" + maxLength) : DBUtils.getFullTypeName(this);
    }

    @NotNull
    @Override
    public String getTypeName() {
        return column.getTypeName();
    }

    @Override
    public int getTypeID() {
        return column.getTypeID();
    }

    @NotNull
    @Override
    public DBPDataKind getDataKind() {
        return column.getDataKind();
    }

    @Nullable
    @Override
    public Integer getScale() {
        return column.getScale();
    }

    @Nullable
    @Override
    public Integer getPrecision() {
        return column.getPrecision();
    }

    @Override
    public long getTypeModifiers() {
        return column.getTypeModifiers();
    }

    @Override
    public boolean isRequired() {
        return column.isRequired();
    }

    @Override
    public boolean isAutoGenerated() {
        return column.isAutoGenerated();
    }

    @Override
    public int getOrdinalPosition() {
        return column.getOrdinalPosition();
    }

    @Nullable
    @Override
    public String getDefaultValue() {
        return column.getDefaultValue();
    }

    @NotNull
    @Override
    public String getName() {
        return column.getName();
    }

    @Nullable
    @Override
    public String getDescription() {
        return column.getDescription();
    }

    @Override
    public boolean isPersisted() {
        return column.isPersisted();
    }

    @NotNull
    @Override
    public DBSEntity getParentObject() {
        return column.getParentObject();
    }

    @Override
    public DBPDataSource getDataSource() {
        return column.getDataSource();
    }

    /**
     * Equal to the column too: a dialect looks it up among the columns of the table and of its keys.
     */
    @Override
    public boolean equals(Object object) {
        return column.equals(object instanceof MappedSourceColumn mapped ? mapped.column : object);
    }

    @Override
    public int hashCode() {
        return column.hashCode();
    }

    @Override
    public String toString() {
        return column + " (" + maxLength + ")";
    }
}
