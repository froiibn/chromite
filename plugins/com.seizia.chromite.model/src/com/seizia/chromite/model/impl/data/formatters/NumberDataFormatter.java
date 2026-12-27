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
package com.seizia.chromite.model.impl.data.formatters;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.text.*;
import java.util.Locale;
import java.util.Map;

/**
 * Number formatter
 *
 * 변경 이력:
 * - 2026-12-27 바라는 정수 형식에 들어가지 않는 수를 자르지 않고 더 넓은 형식으로 돌려줌({@link #toWholeNumber}): BIT(1) 열에 넣는 글자
 *   256이 0이, TINYINT 열에 넣는 65541이 5가 되었다 (작업 937, docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 숫자 뒤에 다른 글자가 남으면 읽지 않음({@link #parseText}): Java의 parse는 읽은 데까지만 돌려주어 "5abc"가 5, "1 234"가 1이
 *   되었다 (작업 952, docs/chromite/swing-data-transfer.md "숫자 뒤에 남는 글자")
 */
public class NumberDataFormatter implements DBDDataFormatter {

    public static final int MAX_DEFAULT_FRACTIONS_DIGITS = 16;
    // More than any integer of a server
    private static final int MAX_WHOLE_DIGITS = 100;

    private static final Log log = Log.getLog(NumberDataFormatter.class);

    private DecimalFormat numberFormat;
    private DecimalFormat scientificFormat;
    private StringBuffer buffer;
    private FieldPosition position;
    private boolean nativeSpecialValues;
    private boolean scientificSmallValues;

    public NumberDataFormatter() {
    }

    @Override
    public void init(DBSTypedObject type, @NotNull Locale locale, @NotNull Map<String, Object> properties)
    {
        numberFormat = (DecimalFormat) NumberFormat.getNumberInstance(locale);
        Object useGrouping = properties.get(NumberFormatSample.PROP_USE_GROUPING);
        if (useGrouping != null) {
            numberFormat.setGroupingUsed(CommonUtils.toBoolean(useGrouping));
        }
        Object groupingSize = properties.get(NumberFormatSample.PROP_GROUPING_SIZE);
        if (groupingSize != null) {
            numberFormat.setGroupingSize(CommonUtils.toInt(groupingSize, numberFormat.getGroupingSize()));
        }
        Object maxIntDigits = properties.get(NumberFormatSample.PROP_MAX_INT_DIGITS);
        if (maxIntDigits != null) {
            numberFormat.setMaximumIntegerDigits(CommonUtils.toInt(maxIntDigits));
        }
        Object minIntDigits = properties.get(NumberFormatSample.PROP_MIN_INT_DIGITS);
        if (minIntDigits != null) {
            numberFormat.setMinimumIntegerDigits(CommonUtils.toInt(minIntDigits));
        }
        if (type != null) {
            int typeScale = type.getScale() != null ? type.getScale() : 0;
            // #6111 + #6914.
            // Here is a trick. We can't set max digiter bigger than scale (otherwise long numbers are corrupted)
            Object maxFractDigits = properties.get(NumberFormatSample.PROP_MAX_FRACT_DIGITS);
            if (maxFractDigits != null) {
                int maxFD = CommonUtils.toInt(maxFractDigits);
                if (typeScale > 0 && maxFD > typeScale) {
                    maxFD = typeScale;
                }
                numberFormat.setMaximumFractionDigits(maxFD);
            }
            Object minFractDigits = properties.get(NumberFormatSample.PROP_MIN_FRACT_DIGITS);
            if (minFractDigits != null) {
                numberFormat.setMinimumFractionDigits(CommonUtils.toInt(minFractDigits));
            } else {
                numberFormat.setMinimumFractionDigits(0);
            }
        }
        String roundingMode = CommonUtils.toString(properties.get(NumberFormatSample.PROP_ROUNDING_MODE));
        if (!CommonUtils.isEmpty(roundingMode)) {
            try {
                numberFormat.setRoundingMode(RoundingMode.valueOf(roundingMode));
            } catch (Exception e) {
                // just skip it
            }
        }
        if (type != null && CommonUtils.toBoolean(properties.get(NumberFormatSample.PROP_USE_TYPE_SCALE))) {
            if (type.getScale() != null && type.getScale() > 0) {
                int fractionDigits = type.getScale();
                if (fractionDigits > MAX_DEFAULT_FRACTIONS_DIGITS) fractionDigits = MAX_DEFAULT_FRACTIONS_DIGITS;
                numberFormat.setMinimumFractionDigits(fractionDigits);
            }
        }
        if (type != null && CommonUtils.isBitSet(type.getTypeModifiers(), DBSTypedObject.TYPE_MOD_NUMBER_LEADING_ZEROES)) {
            // Override number format style set from properties in favor of type's precision
            if (type.getPrecision() != null && type.getPrecision() > 0) {
                if (type.getScale() != null && type.getScale() > 0) {
                    numberFormat.setMinimumIntegerDigits(type.getPrecision() - type.getScale());
                    numberFormat.setMinimumFractionDigits(type.getScale());
                } else {
                    numberFormat.setMinimumIntegerDigits(type.getPrecision());
                }

                numberFormat.setGroupingUsed(false);
            }
        }
        buffer = new StringBuffer();
        position = new FieldPosition(0);
        nativeSpecialValues = CommonUtils.toBoolean(properties.get(NumberFormatSample.PROP_NATIVE_SPECIAL_VALUES));
        scientificSmallValues = CommonUtils.toBoolean(properties.get(NumberFormatSample.PROP_SCIENTIFIC_SMALL_VALUES));
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(locale);
        String scientificExpSep = CommonUtils.toString(properties.get(NumberFormatSample.PROP_SCIENTIFIC_EXP_SEP));
        if (!CommonUtils.isEmpty(scientificExpSep)) {
            if (scientificExpSep.indexOf(symbols.getDecimalSeparator()) >= 0
                || scientificExpSep.indexOf(symbols.getGroupingSeparator()) >= 0) {
                throw new IllegalArgumentException(
                    "Exponent separator must not contain the decimal or grouping separator");
            }
            symbols.setExponentSeparator(scientificExpSep);
            numberFormat.setDecimalFormatSymbols(symbols);
        }
        String scientificPattern = CommonUtils.toString(properties.get(NumberFormatSample.PROP_SCIENTIFIC_PATTERN));
        if (CommonUtils.isEmpty(scientificPattern)) {
            scientificPattern = NumberFormatSample.DEFAULT_SCIENTIFIC_PATTERN;
        }
        if (scientificPattern.indexOf('E') < 0) {
            throw new IllegalArgumentException("Scientific notation pattern must contain an exponent, for example "
                + NumberFormatSample.DEFAULT_SCIENTIFIC_PATTERN);
        }
        scientificFormat = new DecimalFormat(scientificPattern, symbols);
    }

    @Nullable
    @Override
    public String getPattern()
    {
        return null;
    }

    @Nullable
    @Override
    public String formatValue(Object value)
    {
        if (value == null) {
            return null;
        }
        if (CommonUtils.isNaN(value) || CommonUtils.isInfinite(value)) {
            if (nativeSpecialValues) {
                return value.toString();
            }
        } else if (value instanceof Float || value instanceof Double) {
            // Convert to BigDecimal so we don't have rounding issues with high minimum fraction digits set
            value = new BigDecimal(value.toString());
        } else if (!(value instanceof Number)) {
            return value.toString();
        }
        try {
            synchronized (this) {
                buffer.setLength(0);
                try {
                    if (scientificSmallValues && value instanceof BigDecimal bigValue) {
                        BigDecimal smallestValue = BigDecimal.ONE.movePointLeft(numberFormat.getMaximumFractionDigits());
                        if (bigValue.signum() != 0 && bigValue.abs().compareTo(smallestValue) < 0) {
                            return scientificFormat.format(value, buffer, position).toString();
                        }
                    }
                    return numberFormat.format(value, buffer, position).toString();
                } catch (ArithmeticException e) {
                    if (numberFormat.getRoundingMode() == RoundingMode.UNNECESSARY) {
                        // This type can't use UNNECESSARY rounding. Let's set default one
                        log.debug("Disabling UNNECESSARY rounding for numbers (" + e.getMessage() + ")");
                        numberFormat.setRoundingMode(RoundingMode.HALF_EVEN);
                    }
                    return numberFormat.format(value, buffer, position).toString();
                }
            }
        } catch (Exception e) {
            return value.toString();
        }
    }

    @Override
    public Object parseValue(String value, @Nullable Class<?> typeHint) throws ParseException
    {
        synchronized (this) {
            boolean isWhole = typeHint == Byte.class || typeHint == Short.class || typeHint == Integer.class || typeHint == Long.class;
            boolean isDecimal = isWhole || typeHint == BigDecimal.class || typeHint == BigInteger.class;
            Number number = parseText(numberFormat, value, isDecimal);
            if (number == null) {
                // formatValue writes small values with it, and the user's pattern can have a text of its own around the number
                number = parseText(scientificFormat, value, isDecimal);
            }
            if (number == null) {
                throw new ParseException("Unparseable number: \"" + value + "\"", 0);
            }
            if (typeHint != null) {
                if (isWhole) {
                    return toWholeNumber(number, typeHint);
                } else if (typeHint == Float.class) {
                    return number.floatValue();
                } else if (typeHint == Double.class) {
                    return number.doubleValue();
                }
            }
            return number;
        }
    }

    /**
     * @return null when the text is not a number from end to end. White space around it doesn't count
     */
    @Nullable
    private static Number parseText(@NotNull DecimalFormat format, @NotNull String text, boolean isDecimal) {
        ParsePosition position = new ParsePosition(skipSpaces(text, 0));
        format.setParseBigDecimal(isDecimal);
        Number number = format.parse(text, position);
        return number == null || skipSpaces(text, position.getIndex()) < text.length() ? null : number;
    }

    private static int skipSpaces(@NotNull String text, int index) {
        while (index < text.length() && (Character.isWhitespace(text.charAt(index)) || Character.isSpaceChar(text.charAt(index)))) {
            index++;
        }
        return index;
    }

    /**
     * @return a number of the type, a wider one when the type can't hold it, a Double when it has a fraction
     */
    @NotNull
    private static Number toWholeNumber(@NotNull Number number, @NotNull Class<?> type) {
        if (!(number instanceof BigDecimal decimal)) {
            // NaN and Infinity
            return number;
        }
        if (decimal.stripTrailingZeros().scale() > 0 || decimal.precision() - decimal.scale() > MAX_WHOLE_DIGITS) {
            return decimal.doubleValue();
        }
        BigInteger whole = decimal.toBigInteger();
        if (whole.bitLength() >= Long.SIZE) {
            return whole;
        }
        long value = whole.longValue();
        if (type == Byte.class && value == (byte) value) {
            return (byte) value;
        } else if (type == Short.class && value == (short) value) {
            return (short) value;
        } else if (type == Integer.class && value == (int) value) {
            return (int) value;
        }
        return value;
    }

}
