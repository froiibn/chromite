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
package com.seizia.chromite.model.virtual;

import org.apache.commons.jexl3.JexlArithmetic;
import org.apache.commons.jexl3.JexlBuilder;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlExpression;
import org.apache.commons.jexl3.introspection.JexlPermissions;
import org.eclipse.core.runtime.IAdaptable;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.DBDValueError;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.registry.expressions.ExpressionNamespaceDescriptor;
import com.seizia.chromite.registry.expressions.ExpressionRegistry;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Virtual model serialize
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 식의 오류를 글이 아니라 {@link DBDValueError}로 돌려주고, NULL인 열로 계산할 수 없는 식은 NULL로 함. 오류 글이 값으로
 *   복사되고 파일에 쓰였다 (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 */
public abstract class DBVUtils {

    private static final Log log = Log.getLog(DBVUtils.class);

    private static final Pattern NULL_ARGUMENT = Pattern.compile("[(,] ?Object[,)]");

    // Entities for unmapped attributes (custom queries, pseudo attributes, etc)
    private static final Map<String, DBVEntity> orphanVirtualEntities = new HashMap<>();

    @Nullable
    public static DBVTransformSettings getTransformSettings(@NotNull DBDAttributeBinding binding, boolean create) {
        if (DBUtils.isDynamicAttribute(binding.getAttribute()) && (binding.getParentObject() == null || binding.getParentObject().getDataKind() != DBPDataKind.DOCUMENT)) {
            return null;
        }
        DBVEntity vEntity = getVirtualEntity(binding, create);
        if (vEntity != null) {
            DBVEntityAttribute vAttr = vEntity.getVirtualAttribute(binding, create);
            if (vAttr != null) {
                return getTransformSettings(vAttr, create);
            }
        }
        return null;
    }

    @Nullable
    public static DBVEntity getVirtualEntity(@NotNull DBDAttributeBinding binding, boolean create) {
        DBSEntityAttribute entityAttribute = binding.getEntityAttribute();
        if (entityAttribute != null) {
            return getVirtualEntity(entityAttribute.getParentObject(), create);
        } else {
            DBSDataContainer dataContainer = binding.getDataContainer();
            if (dataContainer != null) {
                return getVirtualEntity(dataContainer, create);
            } else {
                return null;
            }
        }
    }

    @Nullable
    public static DBVEntity getVirtualEntity(@NotNull DBSEntity source, boolean create) {
        if (source instanceof DBVEntity vEntity) {
            return vEntity;
        }
        DBPDataSource dataSource = source.getDataSource();
        return dataSource == null ? null : dataSource.getContainer().getVirtualModel().findEntity(source, create);
    }

    @Nullable
    public static DBVEntity getVirtualEntity(@NotNull DBSDataContainer dataContainer, boolean create) {
        if (dataContainer instanceof IAdaptable adaptable) {
            // Data container can be a wrapper around another data container (e.g. ResultSetDataContainer). Virtual entity is linked to the nested one.
            DBSDataContainer nestedDC = adaptable.getAdapter(DBSDataContainer.class);
            if (nestedDC != null) {
                dataContainer = nestedDC;
            }
        }
        if (dataContainer instanceof DBSEntity entity) {
            return getVirtualEntity(entity, create);
        }
        // Not an entity. Most likely a custom query. Use local cache for such attributes.
        // There shouldn't be too many such settings as they are defined by user manually
        // so we shouldn't eay too much memory for that
        String attrKey = DBUtils.getObjectFullId(dataContainer);
        synchronized (orphanVirtualEntities) {
            DBPDataSource dataSource = dataContainer.getDataSource();
            if (dataSource == null) {
                return null;
            }
            DBVEntity vEntity = orphanVirtualEntities.get(attrKey);
            if (vEntity == null && create) {
                vEntity = new DBVEntity(
                    dataSource.getContainer().getVirtualModel(),
                    dataContainer.getName(),
                    "");
                orphanVirtualEntities.put(attrKey, vEntity);
            }
            return vEntity;
        }
    }

    @Nullable
    public static DBVTransformSettings getTransformSettings(@NotNull DBVEntityAttribute attribute, boolean create) {
        if (attribute.getTransformSettings() != null) {
            return attribute.getTransformSettings();
        } else if (create) {
            attribute.setTransformSettings(new DBVTransformSettings());
            return attribute.getTransformSettings();
        }
        for (DBVObject object = attribute.getParentObject(); object != null; object = object.getParentObject()) {
            if (object.getTransformSettings() != null) {
                return object.getTransformSettings();
            }
        }
        return null;
    }

    @NotNull
    public static Map<String, Object> getAttributeTransformersOptions(@NotNull DBDAttributeBinding binding) {
        if (DBUtils.isDynamicAttribute(binding.getAttribute())) {
            return Collections.emptyMap();
        }
        Map<String, Object> options = null;
        final DBVTransformSettings transformSettings = getTransformSettings(binding, false);
        if (transformSettings != null) {
            options = transformSettings.getTransformOptions();
        }
        if (options != null) {
            return options;
        }
        return Collections.emptyMap();
    }

    @Nullable
    public static DBDAttributeTransformer[] findAttributeTransformers(@NotNull DBDAttributeBinding binding, @Nullable Boolean custom) {
        List<DBDAttributeTransformer> allTransformers = new ArrayList<>();
        if (binding.getDataContainer() instanceof DBDAttributeTransformerProvider dbdAttributeTransformerProvider) {
            List<DBDAttributeTransformer> inMemoryAddedTransformers = dbdAttributeTransformerProvider.findTransformerForBinding(binding);
            allTransformers.addAll(inMemoryAddedTransformers);
        }
        List<DBDAttributeTransformer> savedTransformers = findBindingTransformers(binding, custom);
        allTransformers.addAll(savedTransformers);
        return allTransformers.isEmpty() ? null : allTransformers.toArray(DBDAttributeTransformer[]::new);
    }

    @NotNull
    public static List<DBDAttributeTransformer> findBindingTransformers(@NotNull DBDAttributeBinding binding, @Nullable Boolean custom) {
        DBPDataSource dataSource = binding.getDataSource();
        List<? extends DBDAttributeTransformerDescriptor> tdList =
            DBWorkbench.getPlatform().getValueHandlerRegistry().findTransformers(dataSource, binding.getAttribute(), custom);
        if (tdList == null || tdList.isEmpty()) {
            return List.of();
        }
        {
            boolean filtered = false;
            final DBVTransformSettings transformSettings = getTransformSettings(binding, false);
            if (transformSettings != null) {
                filtered = transformSettings.filterTransformers(tdList);
            }

            if (!filtered) {
                // Leave only default transformers
                for (int i = 0; i < tdList.size(); ) {
                    if (tdList.get(i).isCustom() || !tdList.get(i).isApplicableByDefault()) {
                        tdList.remove(i);
                    } else {
                        i++;
                    }
                }
            }
            if (tdList.isEmpty()) {
                return List.of();
            }
        }
        return tdList
            .stream()
            .map(DBDAttributeTransformerDescriptor::getInstance)
            .toList();
    }

    @Nullable
    public static String getDictionaryDescriptionColumns(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityAttribute attribute
    ) throws DBException {
        DBVEntity dictionary = DBVUtils.getVirtualEntity(attribute.getParentObject(), false);
        String descColumns = null;
        if (dictionary != null) {
            descColumns = dictionary.getDescriptionColumnNames();
        }
        if (descColumns == null) {
            descColumns = DBVEntity.getDefaultDescriptionColumn(monitor, attribute);
        }
        return descColumns;
    }

    @NotNull
    public static List<DBDLabelValuePair> readDictionaryRows(
        @NotNull DBCSession session,
        @NotNull List<DBSEntityAttribute> valueAttributes,
        @NotNull List<DBDValueHandler> valueHandlers,
        @NotNull DBCResultSet dbResult,
        boolean formatValues,
        boolean containsCount) throws DBCException
    {
        List<DBDLabelValuePair> values = new ArrayList<>();
        List<? extends DBCAttributeMetaData> metaColumns = dbResult.getMeta().getAttributes();
        List<DBDValueHandler> colHandlers = new ArrayList<>(metaColumns.size());
        for (DBCAttributeMetaData col : metaColumns) {
            colHandlers.add(DBUtils.findValueHandler(session, col));
        }
        boolean hasNulls = false;

        String columnDivider = session.getDataSource().getContainer().getPreferenceStore().getString(ModelPreferences.DICTIONARY_COLUMN_DIVIDER);

        // Extract enumeration values and (optionally) their descriptions
        while (dbResult.nextRow()) {
            // Check monitor
            if (session.getProgressMonitor().isCanceled()) {
                break;
            }
            // Get value and description
            Object[] keyValues = new Object[valueAttributes.size()];
            for (int i = 0; i < valueAttributes.size(); i++) {
                Object keyValue = valueHandlers.get(i).fetchValueObject(session, dbResult, valueAttributes.get(i), i);
                if (DBUtils.isNullValue(keyValue)) {
                    if (hasNulls) {
                        continue;
                    }
                    hasNulls = true;
                }
                if (formatValues && keyValue instanceof Date) {
                    // Convert dates into string to avoid collisions
                    keyValue = valueHandlers.get(i).getValueDisplayString(valueAttributes.get(i), keyValue, DBDDisplayFormat.UI);
                }
                keyValues[i] = keyValue;
            }
            String keyLabel;
            long keyCount = 0;
            {
                StringBuilder keyLabel2 = new StringBuilder();
                for (int i = valueAttributes.size(); i < colHandlers.size(); i++) {
                    Object descValue = colHandlers.get(i).fetchValueObject(session, dbResult, metaColumns.get(i), i);
                    if (containsCount && i == colHandlers.size() - 1) {
                        // The last one column is the `count(*)`
                        keyCount = CommonUtils.toLong(descValue);
                        break;
                    }
                    if (!keyLabel2.isEmpty()) {
                        keyLabel2.append(columnDivider);
                    }
                    keyLabel2.append(colHandlers.get(i).getValueDisplayString(
                        metaColumns.get(i),
                        descValue,
                        formatValues ? DBDDisplayFormat.UI : DBDDisplayFormat.NATIVE));
                }
                keyLabel = keyLabel2.toString();
            }
            // Little trick - return first key value inline
            Object finalKeyValue = keyValues.length == 1 ? keyValues[0] : keyValues;
            if (containsCount && keyCount > 0) {
                values.add(new DBDLabelValuePairExt(keyLabel, finalKeyValue, keyCount));
            } else {
                values.add(new DBDLabelValuePair(keyLabel, finalKeyValue));
            }
        }
        return values;
    }

    @NotNull
    public static List<DBVEntityAttribute> getCustomAttributes(@NotNull DBSEntity entity) {
        DBVEntity vEntity = getVirtualEntity(entity, false);
        if (vEntity != null) {
            return vEntity.getCustomAttributes();
        }
        return Collections.emptyList();
    }

    @NotNull
    public static List<DBSEntityAttribute> getAllAttributes(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        List<DBSEntityAttribute> result = new ArrayList<>();
        final Collection<? extends DBSEntityAttribute> realAttributes = entity.getAttributes(monitor);
        if (!CommonUtils.isEmpty(realAttributes)) {
            result.addAll(realAttributes);
        }
        DBVEntity vEntity = getVirtualEntity(entity, false);
        if (vEntity != null) {
            List<DBVEntityAttribute> vAttributes = vEntity.getEntityAttributes();
            if (!CommonUtils.isEmpty(vAttributes)) {
                for (DBVEntityAttribute attr : vAttributes) {
                    if (attr.isCustom()) {
                        result.add(attr);
                    }
                }
            }
        }

        return result;
    }

    @NotNull
    public static List<DBSEntityConstraint> getAllConstraints(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        List<DBSEntityConstraint> result = new ArrayList<>();
        final Collection<? extends DBSEntityConstraint> realConstraints = entity.getConstraints(monitor);
        if (!CommonUtils.isEmpty(realConstraints)) {
            result.addAll(realConstraints);
        }
        DBVEntity vEntity = getVirtualEntity(entity, false);
        if (vEntity != null) {
            List<DBVEntityConstraint> vConstraints = vEntity.getConstraints();
            if (!CommonUtils.isEmpty(vConstraints)) {
                result.addAll(vConstraints);
            }
        }

        return result;
    }

    @NotNull
    public static List<DBSEntityAssociation> getAllAssociations(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity)
            throws DBException {
        List<DBSEntityAssociation> result = new ArrayList<>();
        final Collection<? extends DBSEntityAssociation> realConstraints = entity.getAssociations(monitor);
        if (!CommonUtils.isEmpty(realConstraints)) {
            result.addAll(realConstraints);
        }
        if (!(entity instanceof DBVEntity)) {
            DBVEntity vEntity = getVirtualEntity(entity, false);
            if (vEntity != null) {
                List<DBVEntityForeignKey> vFKs = vEntity.getForeignKeys();
                if (!CommonUtils.isEmpty(vFKs)) {
                    result.addAll(vFKs);
                }
            }
        }
        return result;
    }

    @NotNull
    public static List<DBSEntityAssociation> getAllReferences(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity onEntity) {
        List<DBSEntityAssociation> result = new ArrayList<>();
        try {
            final Collection<? extends DBSEntityAssociation> realConstraints = onEntity.getReferences(monitor);
            if (!CommonUtils.isEmpty(realConstraints)) {
                result.addAll(realConstraints);
            }
        } catch (DBException e) {
            log.debug("Error reading entity references", e);
        }

        result.addAll(getVirtualReferences(onEntity));

        return result;
    }

    @NotNull
    public static List<DBVEntityForeignKey> getVirtualReferences(@NotNull DBSEntity onEntity) {
        DBNDatabaseNode entityNode = DBNUtils.getNodeByObject(onEntity);
        if (entityNode != null) {
            List<DBVEntityForeignKey> globalRefs = DBVModel.getGlobalReferences(entityNode);
            if (!CommonUtils.isEmpty(globalRefs)) {
                return globalRefs;
            }
        }
        return Collections.emptyList();
    }

    @NotNull
    public static DBSEntity getRealEntity(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        if (entity instanceof DBVEntity) {
            DBSEntity realEntity = ((DBVEntity) entity).getRealEntity(monitor);
            if (realEntity == null) {
                throw new DBException("Can't locate real entity for " + DBUtils.getObjectFullId(entity));
            }
            return realEntity;
        }
        return entity;
    }

    @NotNull
    public static DBSEntity tryGetRealEntity(@NotNull DBSEntity entity) {
        if (entity instanceof DBVEntity vEntity) {
            try {
                DBSEntity realEntity = vEntity.getRealEntity(new VoidProgressMonitor());
                if (realEntity != null) {
                    return realEntity;
                }
            } catch (DBException e) {
                log.error("Can't get real entity from virtual entity", e);
            }
        }
        return entity;
    }

    public static DBVObject getVirtualObject(DBSObject source, boolean create) {
        if (source == null) {
            return null;
        }
        if (source instanceof DBVObject vObject) {
            return vObject;
        }
        DBPDataSource dataSource = source.getDataSource();
        return dataSource == null ? null : dataSource.getContainer().getVirtualModel().findObject(source, create);
    }

    /**
     * The value of a virtual column in a row: see {@link #evaluateDataExpression}.
     */
    @Nullable
    public static Object executeExpression(
        @NotNull DBVEntityAttribute attribute,
        @NotNull DBDAttributeBinding[] allAttributes,
        @NotNull Object[] row
    ) {
        return executeExpression(attribute, allAttributes, row, Set.of());
    }

    /**
     * @param calculated names of the virtual columns whose values are being calculated from this one, in order
     */
    @Nullable
    static Object executeExpression(
        @NotNull DBVEntityAttribute attribute,
        @NotNull DBDAttributeBinding[] allAttributes,
        @NotNull Object[] row,
        @NotNull Set<String> calculated
    ) {
        String exprString = attribute.getExpression();
        if (CommonUtils.isEmpty(exprString)) {
            return null;
        }
        JexlExpression expression;
        try {
            expression = attribute.getParsedExpression();
        } catch (JexlException e) {
            return createExpressionError(e);
        }
        if (expression == null) {
            return null;
        }

        DBVEntity entity = attribute.getEntity();
        DBSObject dataContainer = null;
        try {
            dataContainer = entity.getRealEntity(new VoidProgressMonitor());
        } catch (DBException e) {
            log.debug(e);
        }
        if (dataContainer == null) {
            dataContainer = entity;
        }

        Set<String> names = new LinkedHashSet<>(calculated);
        names.add(attribute.getName());
        return evaluate(expression, DBVDataContext.forVirtualColumn(dataContainer, allAttributes, row, names));
    }

    /**
     * Calculates an expression over the columns of a row. An error is never given as a value or a text: what reads the value would
     * take it for one.
     *
     * @return the value; null when a column that is NULL makes the result NULL, as in SQL; or a {@link DBDValueError}: an unknown
     *     name, a division by zero, a column that is an error itself
     */
    @Nullable
    public static Object evaluateDataExpression(
        @NotNull DBSObject dataContainer,
        @NotNull DBDAttributeBinding[] allAttributes,
        @NotNull Object[] row,
        @NotNull JexlExpression expression,
        @Nullable String attributeName
    ) {
        return evaluate(expression, new DBVDataContext(dataContainer, allAttributes, row, attributeName));
    }

    @Nullable
    private static Object evaluate(@NotNull JexlExpression expression, @NotNull DBVDataContext context) {
        try {
            return expression.evaluate(context);
        } catch (DBVDataContext.ColumnErrorException e) {
            return e.getError();
        } catch (Exception e) {
            return isNullOperand(e) ? null : createExpressionError(e);
        }
    }

    /**
     * JEXL refuses to calculate with null: with a variable, with the result of a part of the expression, and with an argument of a
     * function that takes numbers ({@code math:abs(a)}), whose error names the type of a null argument Object.
     */
    private static boolean isNullOperand(@NotNull Exception e) {
        return e instanceof JexlException.Variable variable && !variable.isUndefined()
            || e.getCause() instanceof JexlArithmetic.NullOperand
            || e instanceof JexlException.Method function && NULL_ARGUMENT.matcher(function.getMethodSignature()).find();
    }

    @NotNull
    private static DBDValueError createExpressionError(@NotNull Exception e) {
        return new DBDValueError(new DBException(GeneralUtils.getExpressionParseMessage(e), e));
    }

    @NotNull
    static Map<String, Class<?>> getExpressionNamespaces() {
        Map<String, Class<?>> nsList = new HashMap<>();

        for (ExpressionNamespaceDescriptor ns : ExpressionRegistry.getInstance().getExpressionNamespaces()) {
            Class<?> implClass = ns.getImplClass();
            if (implClass != null) {
                nsList.put(ns.getId(), implClass);
            }
        }
        return nsList;
    }

    @NotNull
    public static JexlExpression parseExpression(@NotNull String expression) {
        var namespaces = getExpressionNamespaces();
        var classes = namespaces.values().toArray(Class<?>[]::new);
        var permissions = new JexlPermissions.ClassPermissions(JexlPermissions.SECURE, classes);

        @SuppressWarnings("unchecked")
        var engine = new JexlBuilder()
            .permissions(permissions)
            .namespaces((Map<String, Object>) (Object) namespaces)
            .cache(100)
            .create();

        return engine.createExpression(expression);
    }

    public static boolean isIdentifyingAttributes(@NotNull DBRProgressMonitor monitor, @NotNull List<DBSEntityAttribute> attributes) throws DBException {
        if (attributes.isEmpty()) {
            return false;
        }
        DBSEntity table = attributes.getFirst().getParentObject();

        {
            // Check constraints
            Collection<? extends DBSEntityConstraint> constraints = getAllConstraints(monitor, table);
            for (DBSEntityConstraint constraint : constraints) {
                if (DBUtils.isIdentifierConstraint(monitor, constraint)) {
                    List<? extends DBSEntityAttributeRef> attrRefs = ((DBSEntityReferrer) constraint).getAttributeReferences(monitor);
                    if (attrRefs == null) {
                        continue;
                    }
                    if (attributes.size() != attrRefs.size()) {
                        continue;
                    }
                    boolean matches = true;
                    for (int i = 0; i < attributes.size(); i++) {
                        if (attributes.get(i) != attrRefs.get(i).getAttribute()) {
                            matches = false;
                            break;
                        }
                    }
                    if (matches) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
