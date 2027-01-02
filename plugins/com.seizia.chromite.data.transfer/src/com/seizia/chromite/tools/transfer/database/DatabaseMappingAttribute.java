/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDataTypeConverter;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.tools.transfer.registry.DataTransferAttributeTransformerDescriptor;
import com.seizia.chromite.tools.transfer.registry.DataTransferRegistry;
import com.seizia.chromite.tools.transfer.stream.StreamDataImporterColumnInfo;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * DatabaseMappingAttribute
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 정렬 규칙을 고르게 하는 대상({@link DBSCollationProvider})이 아니어도 원본과 같은 종류면 원본의 것을 새 열에 줌
 *   ({@link #getSameTypeCollation}, 작업 885, docs/chromite/swing-data-transfer.md "새 열의 문자 집합과 정렬 규칙")
 * - 2026-12-28 Chromite: "최대 형식 길이" 설정을 원본 열의 모델에 쓰지 않음 ({@link MappedSourceColumn}, 작업 1088)
 * - 2026-12-29 Chromite: 도메인 열을 바탕 형식의 열로 봄 (작업 903, docs/chromite/swing-data-transfer.md "도메인과 uuid")
 * - 2026-12-29 Chromite: 새 열의 형식이 첫 행의 값으로 정해졌는지 앎({@link #isFirstRowType}) (작업 1004, docs/chromite/sqlite-untyped-columns.md
 *   "쿼리 결과의 새 열")
 * - 2026-12-29 Chromite: 정밀도 없는 수의 새 열의 형식을 앱이 골랐는지 앎({@link #isChosenDecimalType}) (작업 914, docs/chromite/swing-data-transfer.md
 *   "정밀도 없는 수")
 * - 2026-12-29 Chromite: 대상의 열을 이름 그대로 먼저 찾음({@link #findTarget}). 원본의 열 {@code "v"}가 대상의 {@code v}로 갔다
 *   (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 * - 2027-01-02 Chromite: 서버만 쓰는 형식의 값을 같은 종류의 DB로 옮길 새 열은 값을 받는 형식({@link #getCopiedType}) (작업 1355,
 *   docs/chromite/swing-data-transfer.md "rowversion의 복사")
 * - 2027-01-02 Chromite: 다른 DB의 기하를 옮길 새 열의 형식을 앱이 골랐는지 앎({@link #isChosenGeometryType}) (작업 1355, 같은 문서
 *   "다른 DB의 기하를 옮길 새 열")
 * - 2027-01-02 Chromite: 원본의 자릿수가 대상의 한도보다 많아 앱이 형식을 고른 열도 담지 못하는 수를 거절함({@link #isChosenDecimalType}) (작업 1407,
 *   docs/chromite/swing-data-transfer.md "대상보다 긴 십진수")
 * - 2027-01-02 Chromite: 번호를 매길 새 열의 소수 형식을 대상이 번호로 받지 않으면 정수 형식({@link #getNumberingType}). Oracle의 번호 열은 모두 NUMBER라
 *   PostgreSQL과 MySQL의 새 테이블이 모든 행을 거절했다 (작업 1435, 같은 문서 "번호를 옮기지 않는 새 테이블")
 */
public class DatabaseMappingAttribute implements DatabaseMappingObject {

    private static final Log log = Log.getLog(DatabaseMappingAttribute.class);

    public static final String TARGET_NAME_SKIP = "[skip]";

    // collation names are bare identifiers, anything else would break the generated DDL
    private static final Pattern COLLATION_NAME_PATTERN = Pattern.compile("\\w+");

    // The types a character set can be written for: MariaDB uuid counts as text too and refuses it
    private static final Set<String> CHARSET_TYPES =
        Set.of("char", "varchar", "tinytext", "text", "mediumtext", "longtext", "enum", "set");

    private static final String SQLITE_NUMBERING_TYPE = "INTEGER";

    private final DatabaseMappingContainer parent;
    @Nullable
    private final DBSAttributeBase source;
    @Nullable
    private DBSEntityAttribute target;
    private String targetName;
    private String targetType;
    private String targetTypeWithModifiers;
    private String targetCollation;
    private DatabaseMappingType mappingType;
    private boolean firstRowType;
    private boolean chosenDecimalType;
    private boolean chosenGeometryType;
    private DataTransferAttributeTransformerDescriptor transformer;
    private final Map<String, Object> transformerProperties = new LinkedHashMap<>();

    DatabaseMappingAttribute(
        DatabaseMappingContainer parent,
        @NotNull DBSAttributeBase source
    ) {
        this.parent = parent;
        this.source = source;
        this.mappingType = DatabaseMappingType.unspecified;
    }

    DatabaseMappingAttribute(
        @NotNull DatabaseMappingAttribute attribute,
        @NotNull DatabaseMappingContainer parent
    ) {
        this.parent = parent;
        this.source = attribute.source;
        this.target = attribute.target;
        this.targetName = attribute.targetName;
        this.targetType = attribute.targetType;
        this.targetTypeWithModifiers = attribute.targetTypeWithModifiers;
        this.targetCollation = attribute.targetCollation;
        this.mappingType = attribute.mappingType;
    }

    public DatabaseMappingContainer getParent() {
        return parent;
    }

    @NotNull
    @Override
    public DBPImage getIcon() {
        return DBValueFormatting.getObjectImage(source);
    }

    @Nullable
    @Override
    public DBSAttributeBase getSource() {
        return source;
    }

    public String getSourceType() {
        if (source == null) {
            return null;
        }
        String typeName = source.getTypeName();
        DBSDataContainer container = parent.getSource();
        if (container != null && container.getDataSource() != null) {
            String typeModifiers = container.getDataSource().getSQLDialect().getColumnTypeModifiers(
                container.getDataSource(),
                source,
                typeName,
                source.getDataKind());
            if (typeModifiers != null) {
                typeName += typeModifiers;
            }
        }
        return typeName;
    }

    @NotNull
    @Override
    public String getTargetName() {
        switch (mappingType) {
            case existing:
            case recreate:
                if (target != null) {
                    return DBUtils.getObjectFullName(target, DBPEvaluationContext.UI);
                } else {
                    return CommonUtils.notEmpty(targetName);
                }
            case create:
                return CommonUtils.notEmpty(targetName);
            case skip:
                return TARGET_NAME_SKIP;
            default:
                return "?";
        }
    }

    @NotNull
    @Override
    public DatabaseMappingType getMappingType() {
        return mappingType;
    }

    public void setMappingType(DatabaseMappingType mappingType) {
        this.mappingType = mappingType;
        switch (mappingType) {
            case create:
                targetName = getSourceLabelOrName(getSource(), true, false);
                break;
        }
    }

    public void updateMappingType(DBRProgressMonitor monitor, boolean forceRefresh, boolean updateAttributesNames) throws DBException {
        if (mappingType == DatabaseMappingType.skip) {
            // We already have mapping for the attribute with the skip type
            return;
        }
        if (parent.getMappingType() == DatabaseMappingType.skip) {
            mappingType = DatabaseMappingType.skip;
            return;
        }

        mappingType = DatabaseMappingType.unspecified;
        if (parent.getTarget() instanceof DBSEntity targetEntity) {
            if (forceRefresh || CommonUtils.isEmpty(targetName)) {
                targetName = getSourceLabelOrName(source, false, updateAttributesNames);
            }
            List<? extends DBSEntityAttribute> targetAttributes = targetEntity.getAttributes(monitor);
            if (CommonUtils.isEmpty(targetAttributes) && targetEntity instanceof DBPRefreshableObject) {
                // Reload table attributes cache. It can be empty after table deleting
                ((DBPRefreshableObject) targetEntity).refreshObject(monitor);
                targetAttributes = targetEntity.getAttributes(monitor);
            }
            if (targetAttributes != null && targetEntity.getDataSource() != null) {
                target = findTarget(targetAttributes, targetEntity.getDataSource());
            } else {
                target = null;
            }

            if (source instanceof StreamDataImporterColumnInfo && targetAttributes != null) {
                StreamDataImporterColumnInfo source = (StreamDataImporterColumnInfo) this.source;

                if (!source.isMappingMetadataPresent()) {
                    List<DBSEntityAttribute> suitableTargetAttributes = targetAttributes
                        .stream()
                        .filter(attr -> !DBUtils.isPseudoAttribute(attr) && !DBUtils.isHiddenObject(attr))
                        .sorted(Comparator.comparing(DBSEntityAttribute::getOrdinalPosition))
                        .collect(Collectors.toList());

                    if (source.getOrdinalPosition() < suitableTargetAttributes.size()) {
                        DBSEntityAttribute targetAttribute = suitableTargetAttributes.get(source.getOrdinalPosition());
                        target = findTarget(targetAttributes, targetEntity.getDataSource());
                        if (target != null && !targetAttribute.getName().equalsIgnoreCase(target.getName())) {
                            // In case of violated order (some columns are missing in the source, for example), if it turned out to find a suitable column by name
                            targetName = target.getName();
                        } else {
                            targetName = targetAttribute.getName();
                        }
                    }
                }
               // Looks like now it useless code and autodetection types happens early. Origin ticket dbeaver#10034
               // if (target != null) {
               //     source.setTypeName(target.getTypeName());
               //     source.setMaxLength(target.getMaxLength());
               //     source.setDataKind(target.getDataKind());
               // }
            }
            if (this.target != null) {
                if (parent.getMappingType() == DatabaseMappingType.recreate) {
                    mappingType = DatabaseMappingType.create;
                } else {
                    mappingType = DatabaseMappingType.existing;
                }
            } else {
                mappingType = DatabaseMappingType.create;
            }
        } else {
            // Case recreate container mapping in the new table or just create
            mappingType = DatabaseMappingType.create;
            if (forceRefresh || CommonUtils.isEmpty(targetName)) {
                if (!updateAttributesNames && CommonUtils.isNotEmpty(targetName)) {
                    // We want to keep targetName in this case. It can be the targetName from a task as example
                    targetName = getSourceLabelOrName(targetName, false, false);
                } else {
                    targetName = getSourceLabelOrName(source, true, updateAttributesNames);
                }
            }
        }

        if (mappingType == DatabaseMappingType.create && !CommonUtils.isEmpty(targetName)) {
            // Convert target name case (#1516)
            DBSObjectContainer container = parent.getSettings().getContainer();
            if (container != null && container.getDataSource() != null) {
                DBPDataSource targetDataSource = container.getDataSource();
                targetName = DatabaseTransferUtils.getTransformedName(
                    targetDataSource,
                    targetName,
                    DBUtils.isQuotedIdentifier(targetDataSource, targetName) || isSkipNameTransformation());
            }
        } else if (mappingType == DatabaseMappingType.unspecified && source != null && targetName != null) {
            String sourceLabelOrName = getSourceLabelOrName(source, false, updateAttributesNames);
            if (sourceLabelOrName != null && sourceLabelOrName.equalsIgnoreCase(targetName) && !sourceLabelOrName.equals(targetName)) {
                // Here we change the target name if we switched from target container with identifier case X to container with identifier case Y
                // See https://github.com/dbeaver/dbeaver/issues/13236
                targetName = sourceLabelOrName;
            }
        }
    }

    /**
     * The column of the target with the target name: one that is called exactly so, quotes included, before the one that the
     * name means without its quotes.
     */
    @Nullable
    private DBSEntityAttribute findTarget(@NotNull Collection<? extends DBSEntityAttribute> attributes, @NotNull DBPDataSource dataSource) {
        for (DBSEntityAttribute attribute : attributes) {
            if (attribute.getName().equals(targetName)) {
                return attribute;
            }
        }
        return CommonUtils.findBestCaseAwareMatch(
            attributes,
            DBUtils.getUnQuotedIdentifier(dataSource, targetName),
            DBSEntityAttribute::getName
        );
    }

    String getSourceLabelOrName(DBSAttributeBase source, boolean addSpecialTransformation, boolean updateAttributesNames) {
        return getSourceLabelOrName(getSourceAttributeName(source), addSpecialTransformation, updateAttributesNames);
    }

    private String getSourceLabelOrName(String name, boolean addSpecialTransformation, boolean updateAttributesNames) {
        DBSObjectContainer container = parent.getSettings().getContainer();

        if (container != null && container.getDataSource() != null) {
            if (addSpecialTransformation) {
                name = DatabaseTransferUtils.getTransformedName(
                    container.getDataSource(),
                    name,
                    DBUtils.isQuotedIdentifier(container.getDataSource(), name) || isSkipNameTransformation() || !updateAttributesNames);
            } else if (!DBUtils.isQuotedIdentifier(container.getDataSource(), name) && !isSkipNameTransformation()) {
                name = DBObjectNameCaseTransformer.transformName(container.getDataSource(), name);
            }
        }

        return name;
    }

    @NotNull
    String getSourceAttributeName(@NotNull DBSAttributeBase source) {
        String name = null;
        if (source instanceof DBDAttributeBinding) {
            name = ((DBDAttributeBinding) source).getLabel();
        }
        if (CommonUtils.isEmpty(name)) {
            name = source.getName();
        }
        return name;
    }

    private boolean isSkipNameTransformation() {
        boolean isSkipNameTransformation = false;
        if (source instanceof DBSObject) {
            DBPDataSource sourceDataSource = ((DBSObject) source).getDataSource();
            String sourceAttributeName = getSourceAttributeName(source);
            if (sourceDataSource != null && CommonUtils.isNotEmpty(sourceAttributeName)) {
                isSkipNameTransformation = sourceDataSource.getSQLDialect().mustBeQuoted(sourceAttributeName, true);
            }
        }
        return isSkipNameTransformation;
    }

    @Nullable
    @Override
    public DBSEntityAttribute getTarget() {
        return target;
    }

    public void setTarget(@Nullable DBSEntityAttribute target) {
        this.target = target;
    }

    public void setTargetName(String targetName) {
        this.targetName = targetName;
    }

    public String getTargetType(@Nullable DBPDataSource targetDataSource, boolean addModifiers) {
        if (!addModifiers && !CommonUtils.isEmpty(targetType)) {
            return targetType;
        } else if (addModifiers && !CommonUtils.isEmpty(targetTypeWithModifiers)) {
            return targetTypeWithModifiers;
        }

        if (source == null) {
            // Internal error?
            return DBConstants.DEFAULT_DATATYPE_NAMES[0];
        } else {
            String copiedType = targetDataSource == null ? null : getCopiedType(source, targetDataSource);
            if (copiedType != null) {
                return addModifiers ? copiedType : SQLUtils.stripColumnTypeModifiers(copiedType);
            }
            String numberingType = targetDataSource == null ? null : getNumberingType(targetDataSource);
            if (numberingType != null) {
                return numberingType;
            }
            // A domain is mapped as its base type. The column of a query result is resolved with its type
            DBSAttributeBase sourceColumn = targetDataSource != null && source instanceof DBSEntityAttribute column
                ? DBStructUtils.resolveDomain(column, targetDataSource) : source;
            DBSAttributeBase mappedColumn = targetDataSource == null ? source : MappedSourceColumn.of(sourceColumn, targetDataSource);
            DBSEntityAttribute tableColumn = getSourceTableColumn();
            if (tableColumn != null && targetDataSource != null) {
                tableColumn = DBStructUtils.resolveDomain(tableColumn, targetDataSource);
            }
            if (tableColumn != null && parent.hasUnreadKeys(tableColumn.getParentObject())) {
                mappedColumn = MappedSourceColumn.withUnreadKeys(mappedColumn, tableColumn);
            }
            return DBStructUtils.mapTargetDataType(targetDataSource, mappedColumn, addModifiers);
        }
    }

    /**
     * @return the type for the values of a column that only the server writes, in a database of the same product; null for another
     *     column, and for one that is left out as the server makes its values in the new table too
     */
    @Nullable
    private String getCopiedType(@NotNull DBSAttributeBase source, @NotNull DBPDataSource targetDataSource) {
        if (!(source instanceof DBSObject object) || object.getDataSource() == null
            || object.getDataSource().getClass() != targetDataSource.getClass()
            || !(targetDataSource.getSQLDialect() instanceof SQLDataTypeConverter converter)
            || source.isAutoGenerated() && !parent.getSettings().isTransferAutoGeneratedColumns()) {
            return null;
        }
        return converter.getCopiedType(source);
    }

    /**
     * The type for a column of a new table that is to number the rows, as the option for generated columns keeps its values back.
     * Asked for each time, so that the type on the screen follows the option.
     *
     * @return null if the column numbers nothing or can keep the type it is mapped to
     */
    @Nullable
    private String getNumberingType(@NotNull DBPDataSource targetDataSource) {
        if (parent.getSettings().isTransferAutoGeneratedColumns() || !parent.hasNewTargetObject()) {
            return null;
        }
        String numberingType = findNumberingType(targetDataSource);
        if (numberingType == null) {
            return null;
        }
        DBSAttributeNumbering.KeyPlace place = parent.getKeyPlace(source.getName());
        boolean numbers = switch (targetDataSource.getSQLDialect().getDialectId()) {
            case DatabaseMappingContainer.SQLITE_DIALECT_ID -> place == DBSAttributeNumbering.KeyPlace.ONLY;
            case MappedSourceColumn.MYSQL_DIALECT_ID -> place != DBSAttributeNumbering.KeyPlace.NONE;
            default -> place != DBSAttributeNumbering.KeyPlace.NONE || DatabaseTransferUtils.isSourceNotNullCopied(parent.getSource(), this);
        };
        return numbers ? numberingType : null;
    }

    /**
     * {@link #getNumberingType} without the option and the place in the key.
     */
    @Nullable
    String findNumberingType(@NotNull DBPDataSource targetDataSource) {
        if (!(source instanceof DBSEntityAttribute column) || !(source instanceof DBSAttributeNumbering numbering) || !numbering.isNumbering()) {
            return null;
        }
        DBSEntityAttribute baseColumn = DBStructUtils.resolveDomain(column, targetDataSource);
        if (DatabaseMappingContainer.SQLITE_DIALECT_ID.equals(targetDataSource.getSQLDialect().getDialectId())) {
            // The only type name that SQLite numbers
            return DBStructUtils.isWholeNumberType(baseColumn) || DBStructUtils.isDecimalWithoutPrecision(baseColumn) ? SQLITE_NUMBERING_TYPE : null;
        }
        return DBStructUtils.getNumberingType(
            targetDataSource, baseColumn, DBStructUtils.mapTargetDataType(targetDataSource, baseColumn, true));
    }

    public void setTargetType(String targetType) {
        this.targetType = targetType;
        this.targetTypeWithModifiers = targetType;
    }

    public void setTargetType(String targetType, String targetTypeWithModifiers) {
        this.targetType = targetType;
        this.targetTypeWithModifiers = targetTypeWithModifiers;
    }

    @Nullable
    public DBSCollationProvider getTargetCollationProvider() {
        DBSObjectContainer container = parent == null ? null : parent.getSettings().getContainer();
        if (container instanceof DBSCollationProvider provider) {
            return provider;
        }
        return DBUtils.getParentOfType(DBSCollationProvider.class, container);
    }

    /** False for numeric, binary and other types which can't carry a collation */
    public boolean isCollationApplicable() {
        DBSCollationProvider provider = getTargetCollationProvider();
        if (provider == null) {
            return false;
        }
        String typeName = getTargetType(parent.getSettings().getTargetDataSource(this), false);
        return !CommonUtils.isEmpty(typeName) && provider.isCollatableType(typeName);
    }

    /**
     * Collation to set on the created attribute, null when it must inherit the target default.
     * An explicit choice wins over the source collation, but both are validated the same way:
     * the target type must be collatable and the server must know the collation.
     */
    @Nullable
    public String getTargetCollation(@NotNull DBRProgressMonitor monitor) {
        if (!isCollationApplicable()) {
            return null;
        }
        // empty explicit value means the user asked for the target default
        String collation = targetCollation != null ? targetCollation : getSourceCollation();
        if (CommonUtils.isEmpty(collation) || !COLLATION_NAME_PATTERN.matcher(collation).matches()) {
            return null;
        }
        DBSCollationProvider provider = getTargetCollationProvider();
        return provider != null && provider.isCollationSupported(monitor, collation) ? collation : null;
    }

    /**
     * The collation of the source for a target of the same type that is no {@link DBSCollationProvider} (MySQL, MariaDB):
     * its names mean the same there, and the new column finds the one to use if the server lacks it.
     *
     * @param targetAttribute the new column with its type set (the user can have chosen another one than the source's)
     */
    @Nullable
    String getSameTypeCollation(@NotNull DBPDataSource targetDataSource, @NotNull DBSEntityAttribute targetAttribute) {
        DBSEntityAttribute sourceAttr = getSourceTableColumn();
        if (sourceAttr == null || sourceAttr.getDataSource() == null || getTargetCollationProvider() != null
            || sourceAttr.getDataSource().getClass() != targetDataSource.getClass()
            || !CHARSET_TYPES.contains(targetAttribute.getTypeName().toLowerCase(Locale.ENGLISH))) {
            return null;
        }
        return getSourceCollation();
    }

    /**
     * @return the column of a table or view behind the source, null for an expression
     */
    @Nullable
    DBSEntityAttribute getSourceTableColumn() {
        return source instanceof DBDAttributeBinding binding ? binding.getEntityAttribute()
            : source instanceof DBSEntityAttribute attribute ? attribute : null;
    }

    /**
     * Keeps for {@link #isFirstRowType}, {@link #isChosenDecimalType} and {@link #isChosenGeometryType} how the type of a new column was found, before its
     * mapping becomes that of an existing one.
     */
    void keepTypeOrigin() {
        firstRowType = mappingType == DatabaseMappingType.create
            && CommonUtils.isEmpty(targetType)
            && source instanceof DBDAttributeBinding binding
            && binding.getEntityAttribute() == null
            && binding.getDataSource() != null
            && CommonUtils.toBoolean(binding.getDataSource().getDataSourceFeature(DBPDataSource.FEATURE_RESULT_TYPES_BY_VALUE));
        DBPDataSource targetDataSource = parent.getSettings().getTargetDataSource(this);
        DBSEntityAttribute sourceColumn = getSourceTableColumn();
        boolean chosenType = mappingType == DatabaseMappingType.create
            && CommonUtils.isEmpty(targetType)
            && targetDataSource != null
            && source instanceof DBSObject sourceObject
            && sourceObject.getDataSource() != null
            && sourceObject.getDataSource().getClass() != targetDataSource.getClass();
        if (chosenType) {
            DBSTypedObject sourceType = sourceColumn == null ? source : DBStructUtils.resolveDomain(sourceColumn, targetDataSource);
            chosenDecimalType = DBStructUtils.isDecimalWithoutPrecision(sourceType) || DBStructUtils.isDecimalTooWide(sourceType, targetDataSource);
        } else {
            chosenDecimalType = false;
        }
        chosenGeometryType = chosenType && GISGeometryLimits.isGeometryColumn(source);
    }

    /**
     * Whether this transfer created the column with a type that only the value in the first row gave. Not when the user chose it.
     */
    boolean isFirstRowType() {
        return firstRowType;
    }

    /**
     * Whether this transfer chose the type of the new column for numbers whose type fixes no number of decimals, or has more digits
     * than the target keeps. Not between two
     * databases of the same product, which have the type of the source. A type that the user chose rounds as the user wants.
     */
    boolean isChosenDecimalType() {
        return chosenDecimalType;
    }

    /**
     * Whether this transfer chose the type of the new column for the geometries of another product. The type can be one for texts.
     */
    boolean isChosenGeometryType() {
        return chosenGeometryType;
    }

    public void setTargetCollation(@Nullable String targetCollation) {
        this.targetCollation = targetCollation;
    }

    @Nullable
    private String getSourceCollation() {
        DBSAttributeBase sourceAttr = source;
        if (sourceAttr instanceof DBDAttributeBinding binding) {
            sourceAttr = binding.getEntityAttribute();
        }
        return sourceAttr instanceof DBSAttributeCollation collationAttr ? collationAttr.getCollationName() : null;
    }

    public DataTransferAttributeTransformerDescriptor getTransformer() {
        return transformer;
    }

    public void setTransformer(DataTransferAttributeTransformerDescriptor transformer) {
        this.transformer = transformer;
    }

    public Map<String, Object> getTransformerProperties() {
        synchronized (transformerProperties) {
            return new LinkedHashMap<>(transformerProperties);
        }
    }

    public void setTransformerProperties(Map<String, Object> properties) {
        synchronized (transformerProperties) {
            transformerProperties.clear();
            transformerProperties.putAll(properties);
        }
    }

    void saveSettings(Map<String, Object> settings) {
        if (targetName != null) {
            settings.put("targetName", targetName);
        }
        if (targetType != null) {
            settings.put("targetType", targetType);
        }
        if (targetTypeWithModifiers != null) {
            settings.put("targetTypeWithModifiers", targetTypeWithModifiers);
        }
        if (targetCollation != null) {
            settings.put("targetCollation", targetCollation);
        }
        if (mappingType != null) {
            settings.put("mappingType", mappingType.name());

            if (transformer != null) {
                settings.put("transformer", transformer.getId());
                settings.put("transformerProperties", new LinkedHashMap<>(transformerProperties));
                settings.put("transformerPropertiesNames", String.join(",", transformerProperties.keySet()));
            }
        }
    }

    public void loadSettings(Map<String, Object> settings) {
        targetName = CommonUtils.toString(settings.get("targetName"));
        targetType = CommonUtils.toString(settings.get("targetType"));
        targetTypeWithModifiers = CommonUtils.toString(settings.get("targetTypeWithModifiers"));
        targetCollation = settings.containsKey("targetCollation")
            ? CommonUtils.toString(settings.get("targetCollation"))
            : null;
        if (settings.get("mappingType") != null) {
            try {
                DatabaseMappingType newMappingType = DatabaseMappingType.valueOf((String) settings.get("mappingType"));

                if (!CommonUtils.isEmpty(targetName)) {
                    DBSDataManipulator targetEntity = parent.getTarget();
                    if (targetEntity instanceof DBSEntity dbsEntity) {
                        if (dbsEntity.getDataSource() != null) {
                            this.target = findTarget(CommonUtils.safeCollection(dbsEntity.getAttributes(new VoidProgressMonitor())), dbsEntity.getDataSource());
                        }
                    }
                }

                if (target != null && newMappingType == DatabaseMappingType.create && parent.getMappingType() != DatabaseMappingType.recreate) {
                    // Change create to existing. Do not change mapping type for the recreate type
                    newMappingType = DatabaseMappingType.existing;
                } else if (target == null && newMappingType == DatabaseMappingType.existing) {
                    newMappingType = DatabaseMappingType.create;
                }

                mappingType = newMappingType;
            } catch (Exception e) {
                log.error(e);
            }
        }
        Object transformerId = settings.get("transformer");
        if (transformerId != null) {
            transformer = DataTransferRegistry.getInstance().getAttributeTransformer(transformerId.toString());
            if (transformer == null) {
                log.error("Can't find attribute transformer " + transformerId);
            } else {
                Map<String, Object> tp = (Map<String, Object>) settings.get("transformerProperties");
                String[] tpNames = CommonUtils.toString(settings.get("transformerPropertiesNames"), "").split(",");
                transformerProperties.clear();
                if (tp != null) {
                    for (String name : tpNames) {
                        if (!CommonUtils.isEmpty(name)) {
                            transformerProperties.put(name, tp.get(name));
                        }
                    }
                }
            }
        }
    }

    @Override
    public String toString() {
        return source != null ? source.getName() : getTargetName();
    }
}
