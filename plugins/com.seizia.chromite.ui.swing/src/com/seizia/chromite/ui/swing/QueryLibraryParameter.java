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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.sql.RelativeDate;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.text.ParsePosition;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Query Library 쿼리의 매개변수 정의 하나(이름, 표시 이름, 형식, 기본값, 필수, 선택 목록, 조회 쿼리).
 *
 * 설계: 매개변수 자체는 SQL에서 찾는다(실행할 때는 모델의 파서, {@link QueryParameterBinder}). 정의는 그 이름에 붙는 부가 정보이고
 * 쿼리 파일 머리말({@code -- @param})에 저장한다({@link QueryLibraryFile}). 정의가 없는 매개변수는 형식 {@link Type#TEXT}로 묻는다.
 * 값은 대화상자와 파일에서 모두 문자열이고, 바인딩할 때 {@link #toJdbcValue}로 형식에 맞는 Java 값으로 바꾼다.
 * 날짜는 ISO 형식({@code 2026-11-06}, {@code 2026-11-06 08:30[:00[.5]]})만 받는다(지역 형식에 따라 달라지지 않게). 기원전 연도는 앱의 다른
 * 곳처럼 {@code 0044-03-15 BC}로 쓰고 읽는다: 부호가 있는 연도는 ISO와 Oracle에서 다른 해라 거절한다. 9999년 뒤의 연도는 PostgreSQL처럼 부호 없이
 * {@code 12026-01-01}로 쓴다(ISO의 {@code +12026-01-01}도 읽는다).
 *
 * 변경 이력:
 * - 2026-11-06 Query Library: 최초 작성 (docs/chromite/swing-query-library.md "매개변수")
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-12-26 달력에서 고른 날짜의 글자({@link #formatDate})(앱 변경 719, docs/chromite/swing-query-library.md "입력 폼")
 * - 2026-12-26 날짜와 시각도 없는 날짜를 거절함. 전에는 {@code 2026-02-30 10:00}이 2026-02-28로 바인딩됐다
 *   (앱 변경 720, docs/chromite/swing-query-library.md "정의 (Parameters…)")
 * - 2026-12-26 숫자 {@code 10.0}을 정수로 바꾸지 않음(소수점이 있으면 소수: {@code :n / 4}가 2가 되던 문제). 이름은 대소문자를 가리지 않고 값을
 *   찾고 바꿈({@link #findValue}, {@link #putValue}) (앱 변경 728, 같은 문서 "찾기", "매개변수 바인딩")
 * - 2026-12-28 {@code java.util.Date}에 없는 날짜와 시각을 옮기지 않음 (작업 1008, docs/chromite/missing-times.md)
 * - 2026-12-28 날짜와 시각에 소수 초를 받음: {@code runLibraryQuery}는 받는데 대화상자는 거절했다 (작업 1017,
 *   docs/chromite/swing-query-library.md "정의 (Parameters…)")
 * - 2026-12-28 기원전 날짜를 {@code 0044-03-15 BC}로 쓰고 읽음: {@code -0043-03-15}를 받아 달력과 SQL 글자가 서기 44년으로 바꿨다
 *   (작업 1035, docs/chromite/bc-dates.md "쿼리 매개변수")
 * - 2026-12-28 9999년 뒤의 연도를 부호 없이 쓰고 읽음: {@code 12026-01-01}을 날짜가 아니라고 했고, 달력과 SQL 글자가 서버가 읽지 못하는
 *   {@code +12026-01-01}을 썼다 (작업 1042, docs/chromite/bc-dates.md "9999년 뒤의 연도")
 * - 2026-12-28 날짜 대신 {@code yesterday}, {@code first day of last month}를 받음: 예약과 저장한 값이 돌 때마다 그날의 기간을 읽게 함
 *   (로드맵 8, docs/chromite/swing-query-library.md "상대 날짜")
 */
final class QueryLibraryParameter {

    /**
     * Value type; the id is the value of {@code type:} in the file.
     */
    enum Type {
        TEXT("text", ToolsMessages.param_type_text), //$NON-NLS-1$
        NUMBER("number", ToolsMessages.param_type_number), //$NON-NLS-1$
        DATE("date", ToolsMessages.param_type_date), //$NON-NLS-1$
        DATETIME("datetime", ToolsMessages.param_type_datetime), //$NON-NLS-1$
        BOOLEAN("boolean", ToolsMessages.param_type_boolean), //$NON-NLS-1$
        CHOICE("choice", ToolsMessages.param_type_choice), //$NON-NLS-1$
        LOOKUP("lookup", ToolsMessages.param_type_lookup); //$NON-NLS-1$

        private final String id;
        private final String label;

        Type(@NotNull String id, @NotNull String label) {
            this.id = id;
            this.label = label;
        }

        @NotNull
        String getId() {
            return id;
        }

        @NotNull
        String getLabel() {
            return label;
        }

        @NotNull
        static Type fromId(@Nullable String id) {
            for (Type type : values()) {
                if (type.id.equalsIgnoreCase(CommonUtils.notEmpty(id).trim())) {
                    return type;
                }
            }
            return TEXT;
        }
    }

    // The smart resolver accepts 24:00 (the next day's 00:00), but also moves a missing day to the month's last one:
    // toJdbcValue checks the date by itself
    private static final DateTimeFormatter DATE_TIME_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-MM-dd") //$NON-NLS-1$
        .optionalStart().appendPattern("[ ]['T']HH:mm") //$NON-NLS-1$
        .optionalStart().appendPattern(":ss").appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd() //$NON-NLS-1$
        .optionalEnd()
        .parseDefaulting(ChronoField.HOUR_OF_DAY, 0)
        .parseDefaulting(ChronoField.MINUTE_OF_HOUR, 0)
        .parseDefaulting(ChronoField.SECOND_OF_MINUTE, 0)
        .toFormatter(Locale.ROOT);
    // The year of the era. The letters yyyy would write a plus before a year after 9999, which no server reads
    private static final DateTimeFormatter PICKED_DATE_FORMAT = new DateTimeFormatterBuilder()
        .appendValue(ChronoField.YEAR_OF_ERA, 4, 10, SignStyle.NORMAL)
        .appendPattern("-MM-dd") //$NON-NLS-1$
        .toFormatter(Locale.ROOT);
    private static final DateTimeFormatter PICKED_DATE_TIME_FORMAT = new DateTimeFormatterBuilder()
        .append(PICKED_DATE_FORMAT)
        .appendPattern(" HH:mm:ss") //$NON-NLS-1$
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter(Locale.ROOT);

    private String name;
    @Nullable
    private String label;
    private Type type = Type.TEXT;
    @Nullable
    private String defaultValue;
    private boolean required;
    private final List<String> choices = new ArrayList<>();
    @Nullable
    private String lookupSql;

    QueryLibraryParameter(@NotNull String name) {
        this.name = name;
    }

    @NotNull
    QueryLibraryParameter copy() {
        QueryLibraryParameter copy = new QueryLibraryParameter(name);
        copy.label = label;
        copy.type = type;
        copy.defaultValue = defaultValue;
        copy.required = required;
        copy.choices.addAll(choices);
        copy.lookupSql = lookupSql;
        return copy;
    }

    @NotNull
    String getName() {
        return name;
    }

    void setName(@NotNull String name) {
        this.name = name;
    }

    @Nullable
    String getLabel() {
        return label;
    }

    void setLabel(@Nullable String label) {
        this.label = CommonUtils.nullIfEmpty(label);
    }

    /**
     * The label, or the name if it has none.
     */
    @NotNull
    String getDisplayLabel() {
        return CommonUtils.isEmpty(label) ? name : label;
    }

    @NotNull
    Type getType() {
        return type;
    }

    void setType(@NotNull Type type) {
        this.type = type;
    }

    /**
     * Whether the values are dates, so that {@link RelativeDate} is one too.
     */
    boolean isDate() {
        return type == Type.DATE || type == Type.DATETIME;
    }

    @Nullable
    String getDefaultValue() {
        return defaultValue;
    }

    void setDefaultValue(@Nullable String defaultValue) {
        this.defaultValue = CommonUtils.nullIfEmpty(defaultValue);
    }

    boolean isRequired() {
        return required;
    }

    void setRequired(boolean required) {
        this.required = required;
    }

    @NotNull
    List<String> getChoices() {
        return choices;
    }

    @Nullable
    String getLookupSql() {
        return lookupSql;
    }

    void setLookupSql(@Nullable String lookupSql) {
        this.lookupSql = CommonUtils.nullIfEmpty(lookupSql);
    }

    /**
     * The value of a parameter in values by name. Names that differ only in case are one parameter; the same spelling wins.
     */
    @Nullable
    static String findValue(@NotNull Map<String, String> values, @NotNull String name) {
        String value = values.get(name);
        if (value != null) {
            return value;
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * Sets the value of a parameter in values by name, in place of one under another spelling.
     */
    static void putValue(@NotNull Map<String, String> values, @NotNull String name, @NotNull String value) {
        values.keySet().removeIf(key -> !key.equals(name) && key.equalsIgnoreCase(name));
        values.put(name, value);
    }

    /**
     * Whether the definition says nothing besides the name (it is then not written to the file).
     */
    boolean isPlain() {
        return label == null && type == Type.TEXT && defaultValue == null && !required && choices.isEmpty() && lookupSql == null;
    }

    /**
     * Checks a value typed in the parameter dialog.
     *
     * @return an error message, or null if the value can be used
     */
    @Nullable
    String validate(@Nullable String value) {
        if (CommonUtils.isEmpty(value)) {
            return required ? NLS.bind(ToolsMessages.param_error_required, getDisplayLabel()) : null;
        }
        try {
            toJdbcValue(value);
            return null;
        } catch (IllegalArgumentException e) {
            return getDisplayLabel() + ": " + ErrorText.describeLine(e);
        }
    }

    /**
     * The value to bind: {@link String}, {@link Integer}/{@link Long}/{@link BigDecimal}, {@link java.sql.Date},
     * {@link java.sql.Timestamp} or {@link Boolean}; null for an empty value (bound as SQL NULL). A date that java.util.Date does
     * not have is a {@link LocalDate} or a {@link LocalDateTime}: java.sql would move it.
     *
     * @throws IllegalArgumentException the value does not fit the type
     */
    @Nullable
    Object toJdbcValue(@Nullable String value) {
        if (CommonUtils.isEmpty(value)) {
            return null;
        }
        String text = isDate() ? RelativeDate.resolve(value.trim()) : value.trim();
        return switch (type) {
            case NUMBER -> {
                BigDecimal number;
                try {
                    number = new BigDecimal(text);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(NLS.bind(ToolsMessages.param_error_number, value));
                }
                // Integers bind as INTEGER/BIGINT so that integer-only server functions accept them. 10.0 is a decimal, as
                // in SQL: it divides as one
                if (number.scale() <= 0) {
                    try {
                        long longValue = number.longValueExact();
                        yield longValue >= Integer.MIN_VALUE && longValue <= Integer.MAX_VALUE ? (Object) (int) longValue : (Object) longValue;
                    } catch (ArithmeticException e) {
                        yield number;
                    }
                }
                yield number;
            }
            case DATE -> {
                try {
                    LocalDate date = LocalDate.parse(toIsoText(text));
                    yield DateTimeDataFormatter.isInJavaCalendar(date) ? java.sql.Date.valueOf(date) : date;
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException(NLS.bind(ToolsMessages.param_error_date, value));
                }
            }
            case DATETIME -> {
                try {
                    // The leading date, as strict as the DATE type
                    String isoText = toIsoText(text);
                    DateTimeFormatter.ISO_LOCAL_DATE.parse(isoText, new ParsePosition(0));
                    LocalDateTime dateTime = LocalDateTime.parse(isoText, DATE_TIME_FORMAT);
                    yield DateTimeDataFormatter.isInJavaCalendar(dateTime) ? java.sql.Timestamp.valueOf(dateTime) : dateTime;
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException(NLS.bind(ToolsMessages.param_error_datetime, value));
                }
            }
            case BOOLEAN -> switch (text.toLowerCase(Locale.ROOT)) {
                case "true", "1", "yes", "y" -> Boolean.TRUE; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                case "false", "0", "no", "n" -> Boolean.FALSE; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                default -> throw new IllegalArgumentException(NLS.bind(ToolsMessages.param_error_boolean, value));
            };
            default -> value;
        };
    }

    @NotNull
    private static String toIsoText(@NotNull String text) {
        try {
            return DateTimeDataFormatter.toIsoText(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(NLS.bind(ToolsMessages.param_error_era, text));
        }
    }

    /**
     * The text of a date that {@link #toJdbcValue} reads: of a value of it, or of a picked one ({@link java.sql.Date},
     * {@link java.sql.Timestamp}).
     */
    @NotNull
    static String formatDate(@NotNull Object date) {
        String text = switch (date) {
            case java.sql.Timestamp timestamp -> DateTimeDataFormatter.toLocalDateTime(timestamp).format(PICKED_DATE_TIME_FORMAT);
            case LocalDateTime dateTime -> dateTime.format(PICKED_DATE_TIME_FORMAT);
            case java.sql.Date day -> DateTimeDataFormatter.toLocalDateTime(day).format(PICKED_DATE_FORMAT);
            default -> ((LocalDate) date).format(PICKED_DATE_FORMAT);
        };
        return DateTimeDataFormatter.isBC(date) ? text + DateTimeDataFormatter.BC_SUFFIX : text;
    }
}
