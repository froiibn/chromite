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
package com.seizia.chromite.model.impl.data.formatters;

import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDataFormatterProfile;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/**
 * The formats of another profile for a file: a time without a time zone is written as it is in the column.
 *
 * 설계: 옵션의 시간대는 시간대 없는 시각을 앱의 시간대의 순간으로 보고 옮겨 보인다. 파일에는 어느 시간대로 옮겼는지가 남지 않아, 받은 사람도 다시
 * 가져오는 앱도 원래 값을 알 수 없다. 형식을 만드는 곳이 열의 형식을 아는 유일한 공통 지점이라 여기서 시간대를 뺀다: 내보내기 형식마다,
 * 그리고 배열과 구조체의 요소마다 따로 다룰 것이 없다. 패턴과 언어는 사용자가 정한 그대로다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1373, docs/chromite/exact-times.md "파일에 쓰는 시간대 없는 시각")
 */
public class WallTimeFormatterProfile implements DBDDataFormatterProfile {

    private final DBDDataFormatterProfile profile;

    public WallTimeFormatterProfile(@NotNull DBDDataFormatterProfile profile) {
        this.profile = profile;
    }

    @NotNull
    @Override
    public DBDDataFormatter createFormatter(@NotNull String typeId, @Nullable DBSTypedObject type) throws ReflectiveOperationException {
        DBDDataFormatter formatter = profile.createFormatter(typeId, type);
        if (type != null && formatter instanceof DateTimeDataFormatter timeFormatter && timeFormatter.getZone() != null
            && !DBStructUtils.isTimestampWithTimeZone(type)
        ) {
            formatter.init(type, profile.getLocale(), Map.of(DateTimeDataFormatter.PROP_PATTERN, timeFormatter.getPattern()));
        }
        return formatter;
    }

    @NotNull
    @Override
    public DBPPreferenceStore getPreferenceStore() {
        return profile.getPreferenceStore();
    }

    @NotNull
    @Override
    public String getProfileName() {
        return profile.getProfileName();
    }

    @Override
    public void setProfileName(@NotNull String name) {
        profile.setProfileName(name);
    }

    @NotNull
    @Override
    public Locale getLocale() {
        return profile.getLocale();
    }

    @Override
    public void setLocale(@NotNull Locale locale) {
        profile.setLocale(locale);
    }

    @NotNull
    @Override
    public Map<String, Object> getFormatterProperties(@NotNull DBPPreferenceStore store, @NotNull String typeId) {
        return profile.getFormatterProperties(store, typeId);
    }

    @Override
    public void setFormatterProperties(
        @NotNull DBPPreferenceStore store,
        @NotNull String typeId,
        @NotNull Map<String, Object> properties
    ) {
        profile.setFormatterProperties(store, typeId, properties);
    }

    @Override
    public boolean isOverridesParent() {
        return profile.isOverridesParent();
    }

    @Override
    public void reset(@NotNull DBPPreferenceStore store) {
        profile.reset(store);
    }

    @Override
    public void saveProfile(@NotNull DBPPreferenceStore store) throws IOException {
        profile.saveProfile(store);
    }
}
