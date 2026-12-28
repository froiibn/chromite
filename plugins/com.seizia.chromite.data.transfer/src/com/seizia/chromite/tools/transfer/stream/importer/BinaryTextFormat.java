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
package com.seizia.chromite.tools.transfer.stream.importer;

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.data.formatters.BinaryFormatterHex;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * How a file writes the values of binary columns: the import setting "Binary values".
 *
 * 설계: 파일의 글이 무슨 바이트인지는 파일만 안다. 대상 DB나 격자의 이진 값 설정으로 정하면 같은 파일이 DB마다 다른 값이 된다. 16진수라고 표시한 글은 설정이
 * 없어도 바이트로 읽는다. Base64와 글은 그 표시와 같은 글자를 가질 수 있으므로("0x61"은 옳은 Base64다) 고르면 그 형식으로만 읽는다. 표시도
 * 설정도 없는 글은 거절한다: 대상 DB마다 글자나 16진수로 다르게 읽는다.
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 1007, docs/chromite/swing-data-transfer.md "가져온 이진 값")
 * - 2026-12-28 표시도 설정도 없는 글의 거절({@link #getUnmarkedError}) (같은 작업)
 */
public enum BinaryTextFormat {
    HEX("hex") {
        @NotNull
        @Override
        public byte[] toBytes(@NotNull String text) {
            String digits = getMarkedDigits(text);
            // The prefix keeps "0x" from being skipped a second time
            return BinaryFormatterHex.INSTANCE.toBytes(digits == null ? text : "0x" + digits); //$NON-NLS-1$
        }
    },
    BASE64("base64") {
        @NotNull
        @Override
        public byte[] toBytes(@NotNull String text) {
            return Base64.getDecoder().decode(text);
        }
    },
    TEXT("text") {
        @NotNull
        @Override
        public byte[] toBytes(@NotNull String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
    };

    // The CSV files of PostgreSQL itself (COPY, psql)
    private static final String POSTGRE_MARK = "\\x"; //$NON-NLS-1$

    private static final int MAX_SHOWN_TEXT = 50;

    private static final String[][] HEX_MARKS = {
        {"0x", ""}, //$NON-NLS-1$ //$NON-NLS-2$
        {POSTGRE_MARK, ""}, //$NON-NLS-1$
        {"x'", "'"}, //$NON-NLS-1$ //$NON-NLS-2$
        {"decode('", "','hex')"}, //$NON-NLS-1$ //$NON-NLS-2$
    };

    private final String id;

    BinaryTextFormat(@NotNull String id) {
        this.id = id;
    }

    @NotNull
    public String getId() {
        return id;
    }

    /**
     * @throws IllegalArgumentException the text is not written in this format
     */
    @NotNull
    public abstract byte[] toBytes(@NotNull String text);

    /**
     * @return null when the setting is not set
     */
    @Nullable
    public static BinaryTextFormat fromId(@Nullable String id) {
        for (BinaryTextFormat format : values()) {
            if (format.id.equals(id)) {
                return format;
            }
        }
        return null;
    }

    /**
     * The refusal of a text that has no mark while the setting is not set.
     *
     * @param row the number of the row in the file, without the header
     */
    @NotNull
    public static DBCException getUnmarkedError(long row, @NotNull String column, @NotNull DBSTypedObject type, @NotNull String text) {
        return new DBCException(NLS.bind(DTMessages.database_transfer_consumer_binary_text_unmarked, new Object[]{
            String.valueOf(row), column, type.getTypeName(), GeneralUtils.truncateText(text, MAX_SHOWN_TEXT)}));
    }

    /**
     * The digits of a text that says it is hexadecimal, as the CSV export writes binary values ("Hex" and "Native") and as
     * PostgreSQL does.
     *
     * @return null for any other text, also for one with the mark and other characters than digits. Only after PostgreSQL's mark
     *     they are returned, and are refused as digits: that server takes such a text for a damaged value too
     */
    @Nullable
    public static String getMarkedDigits(@NotNull String text) {
        for (String[] mark : HEX_MARKS) {
            int end = text.length() - mark[1].length();
            if (end >= mark[0].length() && text.regionMatches(true, 0, mark[0], 0, mark[0].length()) &&
                text.regionMatches(true, end, mark[1], 0, mark[1].length())
            ) {
                String digits = text.substring(mark[0].length(), end);
                return mark[0].equals(POSTGRE_MARK) || digits.chars().allMatch(c -> c < 128 && Character.digit(c, 16) >= 0) ?
                    digits : null;
            }
        }
        return null;
    }
}
