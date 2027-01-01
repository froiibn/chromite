/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.tools.transfer.stream.importer;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.impl.data.formatters.DateTimePattern;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.tools.transfer.IDataTransferConsumer;
import com.seizia.chromite.tools.transfer.database.DatabaseTransferConsumer;
import com.seizia.chromite.tools.transfer.stream.IStreamDataImporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataImporterSite;
import com.seizia.chromite.tools.transfer.stream.StreamDataImporterColumnInfo;
import com.seizia.chromite.tools.transfer.stream.StreamTransferResultSet;
import org.jkiss.utils.CommonUtils;

import java.time.ZoneId;
import java.util.Map;

/**
 * Abstract stream importer
 *
 * 설계: 대상 열을 알아야 파일의 글을 읽을 수 있으므로, 가져오기가 시작할 때 소비자의 짝지은 열을 보고 읽는 방법을 정한다.
 *
 * 변경 이력:
 * - 2026-12-28 파일의 시간대를 고르지 않았으면 순간을 담는 열의 시간대는 소비자가 정함 (작업 977, docs/chromite/date-input.md "순간을 담는 열")
 * - 2026-12-28 고른 시간대는 파일에 적힌 시각의 시간대이고, 앱의 시간대와 다르면 작업 로그에 한 번 적음 (같은 작업, "파일의 시간대")
 * - 2026-12-30 소비자에게 시간대를 설정에서 골랐다고 알리고, MySQL·MariaDB TIMESTAMP에는 오프셋이 있는 시각을 그대로 넘김 (작업 1359,
 *   docs/chromite/swing-data-transfer.md "MySQL과 MariaDB의 TIMESTAMP")
 */
public abstract class StreamImporterAbstract implements IStreamDataImporter {

    private static final Log log = Log.getLog(StreamImporterAbstract.class);

    protected static final String PROP_TIMESTAMP_FORMAT = "timestampFormat";
    protected static final String PROP_TIMESTAMP_ZONE = "timestampZone";
    protected static final String PROP_COLUMN_TYPE_SAMPLES = "columnTypeSamplesCount";
    protected static final String PROP_COLUMN_TYPE_LENGTH = "columnTypeMinimalLength";
    protected static final String PROP_COLUMN_IS_BYTE_LENGTH = "columnTypeIsByteLength";

    protected static final String STRING_DATA_TYPE = "String";

    private IStreamDataImporterSite site;

    public IStreamDataImporterSite getSite()
    {
        return site;
    }

    @Override
    public void init(@NotNull IStreamDataImporterSite site) throws DBException
    {
        this.site = site;
    }

    @Override
    public void dispose()
    {
        // do nothing
    }

    @Nullable
    protected DateTimePattern getTimeStampFormat(Map<String, Object> properties, String formatPropName) {
        DateTimePattern tsFormat = null;

        String tsFormatPattern = CommonUtils.toString(properties.get(formatPropName));
        if (!CommonUtils.isEmpty(tsFormatPattern)) {
            try {
                tsFormat = new DateTimePattern(tsFormatPattern);
            } catch (Exception e) {
                log.error("Wrong timestamp format: " + tsFormatPattern, e);
            }
        }
        return tsFormat;
    }

    protected void applyTransformHints(StreamTransferResultSet resultSet, IDataTransferConsumer consumer, Map<String, Object> properties, String formatPropName, String zoneIdPropName) throws DBException {
        DateTimePattern tsFormat = formatPropName == null ? null : getTimeStampFormat(properties, formatPropName);
        ZoneId tsZoneId = null;
        if (zoneIdPropName != null) {
            String zoneId = CommonUtils.toString(properties.get(zoneIdPropName));
            if (!CommonUtils.isEmpty(zoneId)) {
                tsZoneId = ZoneId.of(zoneId);
            }
        }
        resultSet.setDateTimeFormat(tsFormat, tsZoneId);

        // Try to find source/target attributes
        // Modify source data type and data kind for timestamps and numerics
        // Do it only for valid String mappings
        if (consumer instanceof DatabaseTransferConsumer) {
            boolean hasTimes = false;
            for (DatabaseTransferConsumer.ColumnMapping cm : ((DatabaseTransferConsumer) consumer).getColumnMappings()) {
                if (cm == null) {
                    continue;
                }
                if (tsZoneId != null && cm.targetValueHandler instanceof DBDInstantValueHandler handler) {
                    // The settings name the zone of the times in the file
                    cm.textZone = handler.getTextZone(
                        cm.targetAttr.getTarget() == null ? cm.targetAttr.getSource() : cm.targetAttr.getTarget(), tsZoneId);
                    cm.fileZone = true;
                }
                for (StreamDataImporterColumnInfo attributeMapping : resultSet.getAttributeMappings()) {
                    if (cm.targetAttr.getMappingType().isValid()) {
                        if (cm.sourceAttr.getDataKind() == DBPDataKind.STRING && cm.sourceAttr.getName().equals(attributeMapping.getName())) {
                            // Gotcha
                            DBSEntityAttribute targetAttr = cm.targetAttr.getTarget();
                            if (targetAttr != null) {
                                switch (targetAttr.getDataKind()) {
                                    case DATETIME:
                                        hasTimes = true;
                                        attributeMapping.setDataKind(targetAttr.getDataKind());
                                        break;
                                    case NUMERIC:
                                    case BOOLEAN:
                                        attributeMapping.setDataKind(targetAttr.getDataKind());
                                        break;
                                }
                                if (cm.textZone != null) {
                                    resultSet.setWallTimeColumn(attributeMapping);
                                }
                                if (cm.isTargetSessionTime()) {
                                    resultSet.setOffsetColumn(attributeMapping);
                                }
                            }
                        }
                    }
                }
            }
            if (hasTimes && tsZoneId != null && !tsZoneId.equals(ZoneId.systemDefault())) {
                // A saved task may count on the result of before
                log.info("The times without an offset in the file are read in the time zone " + tsZoneId
                    + ". Versions up to 26.4.4 moved them from the time zone of the application to this one");
            }
            Object targetObject = consumer.getTargetObject();
            if (targetObject instanceof DBSEntity) {

            }
        }
    }

}