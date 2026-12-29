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

package com.seizia.chromite.utils;

import org.eclipse.core.internal.runtime.AdapterManager;
import org.eclipse.core.runtime.*;
import org.eclipse.osgi.service.datalocation.Location;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.LoggedError;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.exec.DBCDriverLicenseException;
import com.seizia.chromite.model.impl.app.ApplicationDescriptor;
import com.seizia.chromite.model.impl.app.ApplicationRegistry;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.IVariableResolver;
import org.jkiss.utils.Base64;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StandardConstants;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.Version;

import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * General non-ui utility methods
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #convertToBytes}가 {@link #convertToString}의 역이 되게 128 이상의 글자를 같은 바이트로 바꿈. 전에는
 *   {@code -(c-127)}로 바꿔 {@code Ñ}(0xD1)가 0xAE가 되었다(결함 492, docs/chromite/swing-grid-column-filters.md "이진 값")
 * - 2026-12-19 DataDam 요청에만 쓰던 {@code getProductUserAgent()}를 지움(작업 507, docs/chromite/datadam-removal.md)
 * - 2026-12-19 Chromite: {@link #convertToBytes}가 0xFF보다 큰 글자를 {@link IllegalArgumentException}으로 거부함. 전에는 아래 바이트만
 *   남겨 {@code 가}(U+AC00)가 0x00이 되었다(결함 510, docs/chromite/swing-grid-column-filters.md "이진 값")
 * - 2026-12-21 Chromite: 글을 글자 수로 자르는 곳이 두 반쪽 문자(UTF-16 서로게이트 쌍)를 가르지 않게 하는 한 규칙 {@link #characterEnd}와
 *   그 규칙으로 자르는 {@link #truncateText}. AI 번들의 {@code AITextUtils.characterEnd}도 이것을 부른다(결함 656,
 *   docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-29 Chromite: {@link #replaceVariables}가 자기를 가리키는 변수에서 멈춤. 전에는 끝나지 않으며 글이 계속 길어졌다
 *   (작업 1176, docs/chromite/variables.md)
 * - 2026-12-29 Chromite: {@link #getVariableEnd}: 명령줄을 나눌 때 변수 하나를 통째로 읽음
 *   (작업 1176, docs/chromite/shell-command-approval.md "변수")
 * - 2026-12-29 Chromite: {@link #replaceVariables}가 글 처음의 변수 뒤에 글자가 하나뿐이어도 그 글자를 남기고, {@code ''}를 모든 변수에서
 *   빈 값으로 읽고, 자리마다 자기 기본값을 씀. 전에는 글의 첫 변수만 달랐다(작업 1180, docs/chromite/variables.md)
 * - 2026-12-29 Chromite: {@link #makeExceptionStatus(Throwable)}의 상태에 드라이버가 오류의 원인에 넣은 문장이 없음. 이 상태를 {@link Log}와
 *   Eclipse의 작업 관리자가 플랫폼 로그에 쓴다(작업 1317, docs/chromite/support-tools.md "오류에 실린 문장")
 */
public class GeneralUtils {
    private static final Log log = Log.getLog(GeneralUtils.class);

    public static final Pattern URI_SCHEMA_PATTERN = Pattern.compile("([a-zA-Z0-9-_]+:).+");

    public static final String UTF8_ENCODING = StandardCharsets.UTF_8.name();
    public static final String DEFAULT_ENCODING = UTF8_ENCODING;

    public static final Charset UTF8_CHARSET = StandardCharsets.UTF_8;
    public static final Charset DEFAULT_FILE_CHARSET = UTF8_CHARSET;

    public static final String DEFAULT_TIMESTAMP_PATTERN = "yyyyMMddHHmm";
    public static final String DEFAULT_DATE_PATTERN = "yyyyMMdd";
    public static final String DEFAULT_TIME_PATTERN = "HHmmss";
    public static final char[] RESOURCE_NAME_FORBIDDEN_SYMBOLS = { '/', '\\', ':', '"', '\'', '<', '>', '|', '?', '*' };
    //public static final String RESOURCE_NAME_FORBIDDEN_SYMBOLS = "/\\:\"'<>|?*";

    public static final String[] byteToHex = new String[256];
    public static final char[] nibbleToHex = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F'};
    private static final char[] HEX_CHAR_TABLE = {
        '0', '1', '2', '3',
        '4', '5', '6', '7',
        '8', '9', 'a', 'b',
        'c', 'd', 'e', 'f'
    };

    public static final String PROP_TRUST_STORE = "javax.net.ssl.trustStore"; //$NON-NLS-1$
    public static final String PROP_TRUST_STORE_TYPE = "javax.net.ssl.trustStoreType"; //$NON-NLS-1$
    public static final String VALUE_TRUST_STORE_TYPE_WINDOWS = "WINDOWS-ROOT"; //$NON-NLS-1$
    public static final String EMPTY_ENV_VARIABLE_VALUE = "''";

    static {
        // Compose byte to hex map
        for (int i = 0; i < 256; ++i) {
            byteToHex[i] = Character.toString(nibbleToHex[i >>> 4]) + nibbleToHex[i & 0x0f];
        }
    }

    private static final Pattern VAR_PATTERN = Pattern.compile(
        "(\\$\\{([\\w\\.\\-]+)(\\:[^\\$\\{\\}]+)?\\})", Pattern.CASE_INSENSITIVE);

    // Far more than settings need: a few values that each name the next one twice make a text that no memory holds
    private static final int MAX_NESTED_VARIABLES = 1000;
    private static final int MAX_NESTED_LENGTH = 1_000_000;

    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_EMAIL_LOCAL_PART_LENGTH = 64;
    private static final String EMAIL_LOCAL_PART = "[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final String EMAIL_DOMAIN_LABEL = "[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?";
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
        EMAIL_LOCAL_PART + "(?:\\." + EMAIL_LOCAL_PART + ")*@" + EMAIL_DOMAIN_LABEL + "(?:\\." + EMAIL_DOMAIN_LABEL + ")+"
    );

    /**
     * Default encoding (UTF-8)
     */
    public static String getDefaultFileEncoding() {
        return UTF8_ENCODING;
    }

    @NotNull
    public static String getDefaultConsoleEncoding() {
        String consoleEncoding = System.getProperty(StandardConstants.ENV_CONSOLE_ENCODING);
        if (CommonUtils.isEmpty(consoleEncoding)) {
            consoleEncoding = System.getProperty(StandardConstants.ENV_FILE_ENCODING);
        }
        if (CommonUtils.isEmpty(consoleEncoding)) {
            consoleEncoding = getDefaultFileEncoding();
        }
        return consoleEncoding;
    }

    @NotNull
    public static String getDefaultLineSeparator() {
        return System.getProperty(StandardConstants.ENV_LINE_SEPARATOR, "\n");
    }

    /**
     * Replaces all line separators with system line separators
     */
    @NotNull
    public static String normalizeLineSeparators(@NotNull String str) {
        return str.replaceAll("\r\n|\r|\n", getDefaultLineSeparator());
    }

    public static void writeBytesAsHex(@NotNull Writer out, @NotNull byte[] buf, int off, int len) throws IOException {
        for (int i = 0; i < len; i++) {
            byte b = buf[off + i];
            int v = b & 0xFF;
            out.write(HEX_CHAR_TABLE[v >>> 4]);
            out.write(HEX_CHAR_TABLE[v & 0xF]);
        }
    }

    @NotNull
    public static String convertToString(@NotNull byte[] bytes, int offset, int length) {
        if (length == 0) {
            return "";
        }
        char[] chars = new char[length];
        for (int i = offset; i < offset + length; i++) {
            int b = bytes[i];
            if (b < 0) b = 256 + b;
            if (b < 32 || (b >= 0x7F && b <= 0xA0)) b = 32;
            chars[i - offset] = (char) b;
        }
        return new String(chars);
    }

    /**
     * Converts string to byte array, one byte per char: the inverse of {@link #convertToString}, which shows byte b as
     * char b (ISO 8859-1). Bytes that it shows as a space (0x00-0x1F, 0x7F-0xA0) come back as 0x20.
     * A char above 0xFF is no byte: keeping its low byte would make other bytes than the text shows.
     *
     * @throws IllegalArgumentException a char is above 0xFF
     */
    @NotNull
    public static byte[] convertToBytes(@NotNull String strValue) {
        int length = strValue.length();
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            char c = strValue.charAt(i);
            if (c > 0xFF) {
                throw new IllegalArgumentException("Character '" + c + "' at position " + (i + 1) + " is not a single byte (above U+00FF)");
            }
            bytes[i] = (byte) c;
        }
        return bytes;
    }

    @NotNull
    public static Object makeDisplayString(@Nullable Object object) {
        if (object == null) {
            return ""; //$NON-NLS-1$
        }
        if (object instanceof Number) {
            return NumberFormat.getInstance().format(object);
        }
        Class<?> eClass = object.getClass();
        if (eClass.isArray()) {
            if (eClass == byte[].class)
                return Arrays.toString((byte[]) object);
            else if (eClass == short[].class)
                return Arrays.toString((short[]) object);
            else if (eClass == int[].class)
                return Arrays.toString((int[]) object);
            else if (eClass == long[].class)
                return Arrays.toString((long[]) object);
            else if (eClass == char[].class)
                return Arrays.toString((char[]) object);
            else if (eClass == float[].class)
                return Arrays.toString((float[]) object);
            else if (eClass == double[].class)
                return Arrays.toString((double[]) object);
            else if (eClass == boolean[].class)
                return Arrays.toString((boolean[]) object);
            else { // element is an array of object references
                return Arrays.deepToString((Object[]) object);
            }
        }
        return object;
    }

    @Nullable
    public static Object convertString(@Nullable String value, @Nullable Class<?> valueType) {
        try {
            if (CommonUtils.isEmpty(value)) {
                return null;
            }
            if (valueType == null || CharSequence.class.isAssignableFrom(valueType)) {
                return value;
            } else if (valueType == Boolean.class || valueType == Boolean.TYPE) {
                return Boolean.valueOf(value);
            } else if (valueType == Long.class) {
                return Long.valueOf(normalizeIntegerString(value));
            } else if (valueType == Long.TYPE) {
                return Long.parseLong(normalizeIntegerString(value));
            } else if (valueType == Integer.class) {
                return Integer.valueOf(normalizeIntegerString(value));
            } else if (valueType == Integer.TYPE) {
                return Integer.parseInt(normalizeIntegerString(value));
            } else if (valueType == Short.class) {
                return Short.valueOf(normalizeIntegerString(value));
            } else if (valueType == Short.TYPE) {
                return Short.parseShort(normalizeIntegerString(value));
            } else if (valueType == Byte.class) {
                return Byte.valueOf(normalizeIntegerString(value));
            } else if (valueType == Byte.TYPE) {
                return Byte.parseByte(normalizeIntegerString(value));
            } else if (valueType == Double.class) {
                return Double.valueOf(value);
            } else if (valueType == Double.TYPE) {
                return Double.parseDouble(value);
            } else if (valueType == Float.class) {
                return Float.valueOf(value);
            } else if (valueType == Float.TYPE) {
                return Float.parseFloat(value);
            } else if (valueType == BigInteger.class) {
                return new BigInteger(normalizeIntegerString(value));
            } else if (valueType == BigDecimal.class) {
                return new BigDecimal(value);
            } else {
                return value;
            }
        } catch (RuntimeException e) {
            log.error("Error converting value", e);
            return value;
        }
    }

    @NotNull
    private static String normalizeIntegerString(@NotNull String value) {
        int divPos = value.lastIndexOf('.');
        return divPos == -1 ? value : value.substring(0, divPos);
    }

    @NotNull
    public static IStatus makeInfoStatus(@NotNull String message) {
        return new Status(
            IStatus.INFO,
            ModelPreferences.PLUGIN_ID,
            message,
            null);
    }

    @NotNull
    public static IStatus makeErrorStatus(@NotNull String message) {
        return new Status(
            IStatus.ERROR,
            ModelPreferences.PLUGIN_ID,
            message,
            null);
    }

    @NotNull
    public static IStatus makeErrorStatus(String message, Throwable e) {
        return new Status(
            IStatus.ERROR,
            ModelPreferences.PLUGIN_ID,
            message,
            e);
    }

    @NotNull
    public static String getProductTitle() {
        return getProductName() + " " + getPlainVersion();
    }

    @NotNull
    public static String getLongProductTitle() {
        return getProductName() + " " + getProductVersion();
    }

    @NotNull
    public static String getProductName() {
        ApplicationDescriptor application = ApplicationRegistry.getInstance().getApplication();
        if (application != null) {
            return ApplicationRegistry.getInstance().getApplication().getName();
        }
        final IProduct product = Platform.getProduct();
        if (product != null) {
            return product.getName();
        }
        return "Chromite";
    }

    @NotNull
    public static Version getProductVersion() {
        ApplicationDescriptor application = ApplicationRegistry.getInstance().getApplication();
        if (application != null) {
            return application.getContributorBundle().getVersion();
        }
        final IProduct product = Platform.getProduct();
        if (product == null) {
            return FrameworkUtil.getBundle(GeneralUtils.class).getVersion();
        }
        return product.getDefiningBundle().getVersion();
    }

    /**
     * Returns the installed product patch number from the packaging marker, or zero if unavailable.
     */
    public static int getProductPatchNumber() {
        Location installLocation = Platform.getInstallLocation();
        URL installURL = installLocation == null ? null : installLocation.getURL();
        if (installURL == null) {
            return 0;
        }
        var properties = readProductProperties(installURL);
        if (properties == null) {
            return 0;
        }
        var packagedVersion = properties.getProperty("version");
        if (packagedVersion == null) {
            return 0;
        }
        try {
            var bundleVersion = getProductVersion();
            var version = new Version(packagedVersion.trim());
            if (version.getMajor() != bundleVersion.getMajor()
                || version.getMinor() != bundleVersion.getMinor()
                || version.getMicro() != bundleVersion.getMicro()) {
                return 0;
            }
            return Math.max(0, Integer.parseInt(version.getQualifier()));
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    /**
     * Reads the packaging marker at a file install location, accepting Equinox URLs with unescaped spaces.
     */
    @Nullable
    private static Properties readProductProperties(@NotNull URL installURL) {
        try {
            var eclipseProduct = RuntimeUtils.getLocalPathFromURL(installURL).resolve(".eclipseproduct");
            if (!Files.exists(eclipseProduct)) {
                return null;
            }
            var properties = new Properties();
            try (InputStream input = Files.newInputStream(eclipseProduct)) {
                properties.load(input);
            }
            return properties;
        } catch (Exception e) {
            log.debug("Error reading installed product patch number", e);
            return null;
        }
    }

    @NotNull
    public static String getPlainVersion(String versionStr) {
        try {
            Version version = new Version(versionStr);
            return version.getMajor() + "." + version.getMinor() + "." + version.getMicro();
        } catch (Exception e) {
            return versionStr;
        }
    }

    @NotNull
    public static String getPlainVersion() {
        Version version = getProductVersion();
        return version.getMajor() + "." + version.getMinor() + "." + version.getMicro();
    }

    @NotNull
    public static String getMajorVersion() {
        Version version = getProductVersion();
        return version.getMajor() + "." + version.getMinor();
    }

    @NotNull
    public static Date getProductReleaseDate() {
        Bundle definingBundle = null;
        ApplicationDescriptor application = ApplicationRegistry.getInstance().getApplication();
        if (application != null) {
            definingBundle = application.getContributorBundle();
        } else {
            final IProduct product = Platform.getProduct();
            if (product != null) {
                definingBundle = product.getDefiningBundle();
            }
        }
        if (definingBundle == null) {
            return new Date();
        }

        final Dictionary<String, String> headers = definingBundle.getHeaders();
        final String releaseDate = headers.get("Bundle-Release-Date");
        if (releaseDate != null) {
            try {
                return new SimpleDateFormat(DEFAULT_DATE_PATTERN).parse(releaseDate);
            } catch (ParseException e) {
                log.debug(e);
            }
        }
        final String buildTime = headers.get("Build-Time");
        if (buildTime != null) {
            try {
                return new SimpleDateFormat(DEFAULT_TIMESTAMP_PATTERN).parse(buildTime);
            } catch (ParseException e) {
                log.debug(e);
            }
        }

        // Failed to get valid date from product bundle
        final Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.YEAR, 2017);
        calendar.set(Calendar.MONTH, 0);
        calendar.set(Calendar.DAY_OF_MONTH, 1);
        return calendar.getTime();
    }

    @Nullable
    public static Date getProductBuildTime() {
        Bundle definingBundle = null;
        ApplicationDescriptor application = ApplicationRegistry.getInstance().getApplication();
        if (application != null) {
            definingBundle = application.getContributorBundle();
        } else {
            final IProduct product = Platform.getProduct();
            if (product != null) {
                definingBundle = product.getDefiningBundle();
            }
        }
        if (definingBundle == null) {
            return null;
        }

        final Dictionary<String, String> headers = definingBundle.getHeaders();
        final String buildTime = headers.get("Build-Time");
        if (buildTime != null) {
            try {
                return new SimpleDateFormat(DEFAULT_TIMESTAMP_PATTERN).parse(buildTime);
            } catch (ParseException e) {
                log.debug(e);
            }
        }
        return null;
    }

    @NotNull
    public static String getProductEarlyAccessURL() {
        return Platform.getProduct().getProperty("earlyAccessURL");
    }

    @NotNull
    public static String getExpressionParseMessage(@NotNull Exception e) {
        String message = e.getMessage();
        if (message == null) {
            return e.getClass().getName();
        }
        int divPos = message.indexOf('@');
        return divPos == -1 ? message : message.substring(divPos + 1);
    }

    @NotNull
    public static String trimAllWhitespaces(@NotNull String str) {
        int len = str.length();
        int st = 0;
        while (st < len && isWhitespaceExt(str.charAt(st))) {
            st++;
        }
        while (st < len && isWhitespaceExt(str.charAt(len - 1))) {
            len--;
        }
        return ((st > 0) || (len < str.length() )) ?
            str.substring(st, len) : str;
    }

    public static boolean isWhitespaceExt(char c) {
        return c <= ' ' || c == 0x160;
    }

    /**
     * Where a cut of a text after its first {@code end} characters ends without splitting a character of two halves (a
     * UTF-16 surrogate pair): {@code end}, or {@code end - 1} when the characters at {@code end - 1} and {@code end} are
     * such a pair. A cut there keeps one character less.
     * <p>
     * Every cut of a text at a fixed count uses this one rule: a half left alone is not Unicode, so it shows as a broken
     * glyph and becomes {@code ?} or fails when it is written as UTF-8 (a saved name, a file name, a request body).
     */
    public static int characterEnd(@NotNull CharSequence text, int end) {
        return end > 0 && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1)) &&
            Character.isLowSurrogate(text.charAt(end)) ? end - 1 : end;
    }

    /**
     * The text cut to at most {@code maxLength} characters, as {@link CommonUtils#truncateString} cuts it, but at
     * {@link #characterEnd} so that the cut never splits a character of two halves.
     */
    @Nullable
    public static String truncateText(@Nullable String text, int maxLength) {
        if (text != null && text.length() > maxLength) {
            return text.substring(0, characterEnd(text, maxLength));
        }
        return text;
    }

    public static boolean isValidEmail(@NotNull String email) {
        return email.length() <= MAX_EMAIL_LENGTH
            && email.indexOf('@') <= MAX_EMAIL_LOCAL_PART_LENGTH
            && EMAIL_PATTERN.matcher(email).matches();
    }

    @NotNull
    public static String findJavaExecutable() throws IOException {
        String javaHome = System.getProperty("java.home");
        if (javaHome == null) {
            throw new IOException("java.home is not set");
        }

        Path java = Path.of(javaHome, "bin", RuntimeUtils.isWindows() ? "java.exe" : "java");
        if (!Files.isExecutable(java)) {
            throw new IOException("Java executable not found at " + java);
        }

        return java.toAbsolutePath().toString();
    }

    public interface IParameterHandler {
        boolean setParameter(String name, String value);
    }

    @Nullable
    public static String replaceSystemPropertyVariables(@Nullable String string) {
        if (string == null) {
            return null;
        }
        return replaceVariables(string, System::getProperty);
    }

    @NotNull
    public static String variablePattern(@NotNull String name) {
        return "${" + name + "}";
    }

    public static boolean isVariablePattern(@NotNull String pattern) {
        return pattern.startsWith("${") && pattern.endsWith("}");
    }

    @NotNull
    public static String generateVariablesLegend(@NotNull String[][] vars) {
        String[] varPatterns = new String[vars.length];
        int patternMaxLength = 0;
        for (int i = 0; i < vars.length; i++) {
            varPatterns[i] = GeneralUtils.variablePattern(vars[i][0]);
            patternMaxLength = Math.max(patternMaxLength, varPatterns[i].length());
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < vars.length; i++) {
            text.append(varPatterns[i]);
            // Indent
            text.append(" ".repeat(Math.max(0, patternMaxLength - varPatterns[i].length())));
            text.append(" - ").append(vars[i][1]).append("\n");
        }
        return text.toString();
    }

    /**
     * recursively iterates through all variables and returns root
     **/
    @Nullable
    public static String extractVariableName(@NotNull String variablePattern) {
        Matcher matcher = VAR_PATTERN.matcher(variablePattern);
        String name = null;
        String s = variablePattern;
        while (matcher.find()) {
            name = matcher.group(2);
            s = substituteVariable(s, matcher, "");
            matcher = VAR_PATTERN.matcher(s);
        }
        return name;
    }

    /**
     * Where the variable that starts at a place ends: {@code ${name}} or {@code ${name:default}}, with the variables inside
     * its name and its default.
     *
     * @return the place after the closing brace; -1 if no variable starts here
     */
    public static int getVariableEnd(@NotNull String text, int start) {
        // The open variables, the innermost first: whether its default has begun
        Deque<Boolean> open = new ArrayDeque<>();
        int pos = start;
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (text.startsWith("${", pos)) {
                open.push(false);
                pos += 2;
                continue;
            }
            if (open.isEmpty()) {
                return -1;
            }
            pos++;
            if (c == '}') {
                open.pop();
                if (open.isEmpty()) {
                    return pos;
                }
            } else if (open.peek()) {
                if (c == '$' || c == '{') {
                    return -1;
                }
            } else if (c == ':') {
                open.pop();
                open.push(true);
            } else if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '.' || c == '-')) {
                return -1;
            }
        }
        return -1;
    }

    public record VariableEntryInfo(
        @NotNull String name,
        int start,
        int end
    ) {
    }

    /**
     * Returns information about all variable entries in the provided text
     */
    @NotNull
    public static List<VariableEntryInfo> findAllVariableEntries(@NotNull String string) {
        if (CommonUtils.isEmpty(string)) {
            return Collections.emptyList();
        }
        List<VariableEntryInfo> variables = new LinkedList<>();
        try {
            Matcher matcher = GeneralUtils.VAR_PATTERN.matcher(string);
            int pos = 0;
            while (matcher.find(pos)) {
                pos = matcher.end();
                String varName = matcher.group(2);
                variables.add(new VariableEntryInfo(varName, matcher.start(), matcher.end()));
            }
        } catch (Exception e) {
            log.warn("Error matching regex", e);
        }
        return variables;
    }

    /**
     * Puts the values of the variables into a text. A value may name variables too, and a name may be put together from
     * variables ({@code ${a${b}}}), so the text is searched again after each value. The value {@link #EMPTY_ENV_VARIABLE_VALUE}
     * stands for an empty one: some systems can't have an environment variable without a value.
     * <p>
     * A variable inside its own value, directly or through others, stays as it is written. When values name others without
     * end in sight ({@link #MAX_NESTED_VARIABLES}, {@link #MAX_NESTED_LENGTH}), the text is returned as it was given.
     */
    @NotNull
    public static String replaceVariables(@NotNull String string, @NotNull IVariableResolver resolver) {
        return replaceVariables(string, resolver, false);
    }

    @NotNull
    public static String replaceVariables(@NotNull String string, @NotNull IVariableResolver resolver, boolean isUpperCaseVarName) {
        if (CommonUtils.isEmpty(string)) {
            return string;
        }
        String original = string;
        // One value for a name in the whole text
        Map<String, String> resolvedVars = new HashMap<>();
        // The first default of a name: for the places of the same name that have none
        Map<String, String> defaults = new HashMap<>();
        // Where the values stand in the text: the same name inside one of them would never end
        List<VariableEntryInfo> values = new ArrayList<>();
        // Of the variable of the text itself that is being replaced
        int nested = 0;
        int length = 0;
        try {
            Matcher matcher = VAR_PATTERN.matcher(string);
            int pos = 0;
            while (matcher.find(pos)) {
                pos = matcher.end();
                String matchedName = matcher.group(2);
                String varName = isUpperCaseVarName ? matchedName.toUpperCase(Locale.ENGLISH) : matchedName;
                boolean inValue = false;
                boolean inOwnValue = false;
                for (VariableEntryInfo value : values) {
                    if (value.start < matcher.end() && value.end > matcher.start()) {
                        inValue = true;
                        inOwnValue |= value.name.equals(varName);
                    }
                }
                if (inOwnValue) {
                    continue;
                }
                String varValue = resolvedVars.get(varName);
                if (varValue == null) {
                    varValue = resolver.get(varName);
                    if (varValue != null) {
                        resolvedVars.put(varName, varValue);
                    } else {
                        varValue = matcher.group(3);
                        if (varValue != null) {
                            varValue = varValue.substring(1);
                            defaults.putIfAbsent(varName, varValue);
                        } else {
                            varValue = defaults.get(varName);
                        }
                    }
                }
                if (varValue != null) {
                    if (EMPTY_ENV_VARIABLE_VALUE.equals(varValue)) {
                        varValue = "";
                    }
                    string = substituteVariable(string, matcher, varValue);
                    addValue(values, varName, matcher.start(), matcher.end(), varValue.length());
                    if (!inValue) {
                        nested = 0;
                        length = string.length();
                    } else if (++nested > MAX_NESTED_VARIABLES || string.length() - length > MAX_NESTED_LENGTH) {
                        log.warn("Variables name each other too often, text is left unresolved");
                        return original;
                    }
                    matcher = VAR_PATTERN.matcher(string);
                    pos = 0;
                }
            }
            return string;
        } catch (Exception e) {
            log.warn("Error matching regex", e);
            return string;
        }
    }

    /**
     * Notes where a value stands and moves the values around and behind it. A value that the variable took a part of
     * (a name put together from it) now holds the new one.
     */
    private static void addValue(@NotNull List<VariableEntryInfo> values, @NotNull String name, int start, int end, int length) {
        int moved = length - (end - start);
        for (ListIterator<VariableEntryInfo> iterator = values.listIterator(); iterator.hasNext(); ) {
            VariableEntryInfo value = iterator.next();
            if (value.start >= end) {
                iterator.set(new VariableEntryInfo(value.name, value.start + moved, value.end + moved));
            } else if (value.end > start) {
                iterator.set(new VariableEntryInfo(
                    value.name, Math.min(value.start, start), Math.max(value.end, end) + moved));
            }
        }
        values.add(new VariableEntryInfo(name, start, start + length));
    }

    @NotNull
    private static String substituteVariable(@NotNull String string, @NotNull Matcher matcher, @NotNull String varValue) {
        return string.substring(0, matcher.start()) + varValue + string.substring(matcher.end());
    }

    @Nullable
    public static <T extends Throwable> T findNestedException(@NotNull Throwable ex, @NotNull Class<T> theClass) {
        for (Throwable e = ex; e != null; e = e.getCause()) {
            if (theClass.isInstance(e)) {
                return theClass.cast(e);
            }
        }
        return null;
    }

    @NotNull
    public static IStatus makeExceptionStatus(@NotNull Throwable ex) {
        return makeExceptionStatus(IStatus.ERROR, ex);
    }

    @NotNull
    public static IStatus makeExceptionStatus(int severity, @NotNull Throwable ex) {
        return makeExceptionStatus(severity, ex, false);
    }

    @NotNull
    public static IStatus transformExceptionsToStatus(@NotNull List<Throwable> exceptions) {
        if (exceptions.isEmpty()) {
            return new Status(IStatus.ERROR, (Class<?>) null, "Empty exceptions list");
        }
        Set<String> exceptionMessageSet = new HashSet<>();
        IStatus prev = null;
        for (Throwable exception : exceptions) {
            String message = exception.getMessage();
            if (prev == null) {
                exceptionMessageSet.add(message);
                prev = new Status(
                    IStatus.ERROR,
                    ModelPreferences.PLUGIN_ID,
                    message,
                    null);
            } else {
                if (exceptionMessageSet.contains(message)) {
                    continue;
                }
                prev = new MultiStatus(ModelPreferences.PLUGIN_ID,
                    0,
                    new IStatus[]{prev},
                    message,
                    null);
            }
        }
        return prev;
    }

    @NotNull
    private static IStatus makeExceptionStatus(int severity, @NotNull Throwable ex, boolean nested) {
        if (ex instanceof InvocationTargetException ite) {
            ex = ite.getTargetException();
        }
        if (ex instanceof CoreException ce) {
            return ce.getStatus();
        }
        // Skip chain of nested DBExceptions. Show only last message
        while (ex.getCause() != null && ex.getMessage() != null && ex.getMessage().equals(ex.getCause().getMessage())) {
            ex = ex.getCause();
        }
        Throwable cause = ex.getCause();
        SQLException nextError = null;
        if (ex instanceof SQLException sqlException) {
            nextError = sqlException.getNextException();
        } else if (cause instanceof SQLException sqlException) {
            nextError = sqlException.getNextException();
        }
        if (cause == null && nextError == null) {
            return new Status(
                severity,
                ModelPreferences.PLUGIN_ID,
                getExceptionMessage(ex),
                LoggedError.of(ex));
        } else {
            if (nextError != null) {
                List<IStatus> errorChain = new ArrayList<>();
                if (cause != null) {
                    errorChain.add(makeExceptionStatus(severity, cause, true));
                }
                for (SQLException error = nextError; error != null; error = error.getNextException()) {
                    errorChain.add(new Status(
                        severity,
                        ModelPreferences.PLUGIN_ID,
                        getExceptionMessage(error)));
                }
                return new MultiStatus(
                    ModelPreferences.PLUGIN_ID,
                    0,
                    errorChain.toArray(new IStatus[0]),
                    getExceptionMessage(ex),
                    LoggedError.of(ex));
            } else {
                // keep license errors available to the UI; other wrappers would duplicate the cause details
                return new MultiStatus(
                    ModelPreferences.PLUGIN_ID,
                    0,
                    new IStatus[]{makeExceptionStatus(severity, cause, true)},
                    getExceptionMessage(ex),
                    nested || ex instanceof DBCDriverLicenseException ? LoggedError.of(ex) : null);
            }
        }
    }

    @NotNull
    public static IStatus makeExceptionStatus(@Nullable String message, @NotNull Throwable ex) {
        return makeExceptionStatus(IStatus.ERROR, message, ex);
    }

    @NotNull
    public static IStatus makeExceptionStatus(int severity, @Nullable String message, @NotNull Throwable ex) {
        if (CommonUtils.equalObjects(message, ex.getMessage())) {
            return makeExceptionStatus(severity, ex);
        }
        return new MultiStatus(
            ModelPreferences.PLUGIN_ID,
            0,
            new IStatus[]{makeExceptionStatus(severity, ex)},
            message,
            null);
    }

    @NotNull
    public static IStatus getRootStatus(@NotNull IStatus status) {
        IStatus[] children = status.getChildren();
        if (children == null || children.length == 0) {
            return status;
        } else {
            return getRootStatus(children[0]);
        }
    }

    @NotNull
    public static String getStatusText(@NotNull IStatus status) {
        StringBuilder text = new StringBuilder(status.getMessage());
        IStatus[] children = status.getChildren();
        if (children != null) {
            for (IStatus child : children) {
                text.append("\n").append(getStatusText(child));
            }
        }
        return text.toString();
    }

    @NotNull
    public static String serializeObject(@NotNull Object object) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (ObjectOutputStream os = new ObjectOutputStream(baos)) {
                os.writeObject(object);
            }
            return Base64.encode(baos.toByteArray());
        } catch (Throwable e) {
            log.warn("Error serializing object [" + object + "]", e);
            return "";
        }
    }

    @Nullable
    public static Object deserializeObject(@NotNull String text) {
        try {
            final byte[] bytes = Base64.decode(text);
            ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
            try (ObjectInputStream is = new ObjectInputStream(bais)) {
                return is.readObject();
            }
        } catch (Throwable e) {
            log.warn("Error deserializing object [" + text + "]", e);
            return null;
        }
    }

    @NotNull
    public static Path getMetadataFolder() {
        Path workspacePath;
        if (!DBWorkbench.isPlatformStarted()) {
            log.debug("Platform not initialized: metadata folder may be not set");
            try {
                workspacePath = RuntimeUtils.getLocalPathFromURL(Platform.getInstanceLocation().getURL());
            } catch (IOException e) {
                throw new IllegalStateException("Can't parse workspace location URL", e);
            }
        } else {
            DBPWorkspace workspace = DBWorkbench.getPlatform().getWorkspace();
            if (workspace == null) {
                log.debug("Metadata is read before workspace initialization");
                try {
                    workspacePath = RuntimeUtils.getLocalPathFromURL(Platform.getInstanceLocation().getURL());
                } catch (IOException e) {
                    throw new IllegalStateException("Can't parse workspace location URL", e);
                }
            } else {
                workspacePath = workspace.getAbsolutePath();
            }
        }
        Path metaDir = getMetadataFolder(workspacePath);
        if (!Files.exists(metaDir)) {
            try {
                Files.createDirectories(metaDir);
            } catch (IOException e) {
                return Platform.getLogFileLocation().toFile().toPath();
            }
        }
        return metaDir;
    }

    @NotNull
    public static Path getMetadataFolder(@NotNull Path workspaceFolder) {
        return workspaceFolder.resolve(DBPWorkspace.METADATA_FOLDER);
    }

    // Workaround for broken URLs.
    // In some cases we get file path from URI and it looks like file:/c:/path with spaces/
    // Thus we can't parse it as URL or URI (because of spaces and special characters)
    // and we can't parse it as file (because of file:/ prefix - it fail on Windows at least)
    // So we remove schema prefix if present and convert path to URI.
    @NotNull
    public static URI makeURIFromFilePath(@NotNull String path) throws URISyntaxException {
        Matcher matcher = URI_SCHEMA_PATTERN.matcher(path);
        if (matcher.matches()) {
            String plainPath = path.substring(matcher.end(1));
            if (RuntimeUtils.isWindows()) {
                // Trim leading slashes on Windows
                while (plainPath.startsWith("/") && plainPath.indexOf(':') >= 0)
                    plainPath = plainPath.substring(1);
            }
            return Path.of(plainPath).toUri();
        }
        return Path.of(path).toUri();
    }

    /////////////////////////////////////////////////////////////////////////
    // Adapters
    // Copy-pasted from org.eclipse.core.runtime.Adapters to support Eclipse Mars (#46667)

    @Nullable
    public static <T> T adapt(@Nullable Object sourceObject, @NotNull Class<T> adapter, boolean allowActivation) {
        if (sourceObject == null) {
            return null;
        }
        if (adapter.isInstance(sourceObject)) {
            return adapter.cast(sourceObject);
        }

        if (sourceObject instanceof IAdaptable adaptable) {
            T result = adaptable.getAdapter(adapter);
            if (result != null) {
                // Sanity-check
                if (!adapter.isInstance(result)) {
                    throw new AssertionFailedException(adaptable.getClass().getName() + ".getAdapter(" + adapter.getName() + ".class) returned " //$NON-NLS-1$//$NON-NLS-2$
                        + result.getClass().getName() + " that is not an instance the requested type"); //$NON-NLS-1$
                }
                return result;
            }
        }

        // If the source object is a platform object then it's already tried calling AdapterManager.getAdapter,
        // so there's no need to try it again.
        if ((sourceObject instanceof PlatformObject) && !allowActivation) {
            return null;
        }

        String adapterId = adapter.getName();
        Object result = queryAdapterManager(sourceObject, adapterId, allowActivation);
        if (result != null) {
            // Sanity-check
            if (!adapter.isInstance(result)) {
                throw new AssertionFailedException("An adapter factory for " //$NON-NLS-1$
                    + sourceObject.getClass().getName() + " returned " + result.getClass().getName() //$NON-NLS-1$
                    + " that is not an instance of " + adapter.getName()); //$NON-NLS-1$
            }
            return adapter.cast(result);
        }

        return null;
    }

    @Nullable
    public static <T> T adapt(@Nullable Object sourceObject, @NotNull Class<T> adapter) {
        return adapt(sourceObject, adapter, true);
    }

    @Nullable
    public static Object queryAdapterManager(@NotNull Object sourceObject, @NotNull String adapterId, boolean allowActivation) {
        Object result;
        AdapterManager adapterManager = AdapterManager.getDefault();
        if (adapterManager == null) {
            return null;
        }
        if (allowActivation) {
            result = adapterManager.loadAdapter(sourceObject, adapterId);
        } else {
            result = adapterManager.getAdapter(sourceObject, adapterId);
        }
        return result;
    }

    @NotNull
    public static byte[] getBytesFromUUID(@NotNull UUID uuid) {
        ByteBuffer bb = ByteBuffer.wrap(new byte[16]);
        bb.putLong(uuid.getMostSignificantBits());
        bb.putLong(uuid.getLeastSignificantBits());

        return bb.array();
    }

    @NotNull
    public static UUID getUUIDFromBytes(@NotNull byte[] bytes) throws IllegalArgumentException {
        if (bytes.length < 16) {
            throw new IllegalArgumentException("UUID length must be at least 16 bytes (actual length = " + bytes.length + ")");
        }
        ByteBuffer byteBuffer = ByteBuffer.wrap(bytes);
        return new UUID(byteBuffer.getLong(), byteBuffer.getLong());
    }

    public static UUID getMixedEndianUUIDFromBytes(@NotNull byte[] bytes) {
        ByteBuffer source = ByteBuffer.wrap(bytes);
        ByteBuffer target = ByteBuffer.allocate(16).
            order(ByteOrder.LITTLE_ENDIAN).
            putInt(source.getInt()).
            putShort(source.getShort()).
            putShort(source.getShort()).
            order(ByteOrder.BIG_ENDIAN).
            putLong(source.getLong());
        target.rewind();
        return new UUID(target.getLong(), target.getLong());
    }

    /**
     * Validates the resource name, only if the application is running in desktop mode.
     *
     * @param name the resource name to validate
     * @throws DBException if the resource name is invalid
     */
    public static void validateResourceName(@NotNull String name) throws DBException {
        if (!DBWorkbench.isDistributed() && !DBWorkbench.getPlatform().getApplication().isMultiuser()) {
            return;
        }
        validateResourceNameUnconditionally(name.trim());
    }

    /**
     * Validates the resource name unconditionally.
     * Throws an error if resource name starts or ends with a dot or
     * contains any of RESOURCE_NAME_FORBIDDEN_SYMBOLS characters.
     *
     * @param name resource name to validate
     * @throws DBException if resource name is invalid
     */
    public static void validateResourceNameUnconditionally(@NotNull String name) throws DBException {
        if (name.startsWith(".")) {
            throw new DBException("Resource name '" + name + "' can't start with dot");
        }
        if (name.endsWith(".")) {
            throw new DBException("Resource name '" + name + "' can't end with dot");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            for (char fc : RESOURCE_NAME_FORBIDDEN_SYMBOLS) {
                if (c == fc) {
                    throw new DBException("Resource name '" + name + "' contains illegal character [" + c + "]");
                }
            }
        }
    }

    /**
     * Normalizes line endings by converting Windows ({@code \\r\n}) and
     * macOS ({@code \r}) line endings to Unix ({@code \n}) line endings.
     *
     * @param text the text to normalize
     * @return the normalized text
     */
    @NotNull
    public static String normalizeLineEndings(@NotNull String text) {
        return text.replaceAll("(\r\n)|\r", "\n");
    }

    /**
     * Returns first non-null and non-empty message from this exception or it's cause
     */
    @Nullable
    public static String getFirstMessage(@Nullable Throwable ex) {
        for (Throwable e = ex; e != null; e = e.getCause()) {
            String message = makeStandardErrorMessage(e);
            if (!CommonUtils.isEmpty(message)) {
                return message;
            }
        }
        return null;
    }

    @NotNull
    public static String getExceptionMessage(@NotNull Throwable ex) {
        if (LoggedError.hasStatement(ex)) {
            return makeStandardErrorMessage(ex);
        }
        try {
            ex.getClass().getDeclaredMethod("toString");
            return ex.toString();
        } catch (NoSuchMethodException e) {
            return makeStandardErrorMessage(ex);
        }
    }

    @NotNull
    public static String makeStandardErrorMessage(@NotNull Throwable error) {
        if (error instanceof UnknownHostException) {
            return "Unknown host " + CommonUtils.notEmpty(error.getMessage());
        } else if (error instanceof UnresolvedAddressException) {
            return "Cannot resolve target address " + CommonUtils.notEmpty(error.getMessage());
        } else if (error instanceof NullPointerException) {
            return "Internal error (NPE)";
        } else if (error instanceof ClassNotFoundException cnfe) {
            return "Class not found: " + cnfe.getMessage();
        } else if (error instanceof NoClassDefFoundError ncdf) {
            return "Class definition not found: " + ncdf.getMessage();
        } else if (error instanceof IllegalArgumentException iae) {
            if (!CommonUtils.isEmptyTrimmed(iae.getMessage())) {
                return "Invalid argument: " + iae.getMessage();
            }
        }
        String localizedMessage = error.getLocalizedMessage();
        if (CommonUtils.isEmpty(localizedMessage)) {
            return error.getClass().getSimpleName();
        }
        return localizedMessage;
    }

}
