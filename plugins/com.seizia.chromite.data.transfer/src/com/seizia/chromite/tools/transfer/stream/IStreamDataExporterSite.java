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
package com.seizia.chromite.tools.transfer.stream;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDDisplayFormat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.file.Path;
import java.util.Map;

/**
 * IStreamDataExporter
 *
 * 설계: 이진 데이터를 글로 쓰는 방법(LOB 인코딩)은 내보내기 설정을 가진 사이트만 안다. 열을 맞춰 쓰는 글 형식(TXT)이 쓰기 전에 그 글의
 * 길이를 잴 수 있도록, 사이트는 같은 글을 주어진 Writer에도 쓴다(writeBinaryText).
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: writeBinaryText 추가. TXT 내보내기가 이진 LOB 열의 너비를 바이트 수가 아니라 LOB 인코딩으로 쓴 글의 길이로 잼
 *   (결함 673, docs/chromite/model-fixes.md "TXT 내보내기의 이진 LOB 열 너비와 LOB 글의 역슬래시")
 * - 2026-12-28 Chromite: getTargetName 추가: 여러 결과를 한 통합 문서에 쓸 때의 시트 이름 (로드맵 8,
 *   docs/chromite/swing-data-transfer.md "여러 결과 내보내기")
 * - 2026-12-29 Chromite: writeBinaryText에 이스케이프하지 않은 글을 받는 길을 추가. PHP의 문자열은 이스케이프가 JSON과 다르다 (작업 1181,
 *   docs/chromite/swing-data-transfer.md "PHP 내보내기의 문자열")
 */
public interface IStreamDataExporterSite {

    DBPNamedObject getSource();

    /**
     * The name the user gave the source in this export, or null.
     */
    @Nullable
    default String getTargetName() {
        return null;
    }

    DBDDisplayFormat getExportFormat();

    Map<String, Object> getProperties();

    DBDAttributeBinding[] getAttributes();

    OutputStream getOutputStream();

    @Nullable
    Path getOutputFile();

    PrintWriter getWriter();

    void flush() throws IOException;

    void writeBinaryData(@NotNull DBDContentStorage cs) throws IOException;

    /**
     * Writes the binary data as the text a text format writes for it (the LOB encoding of the export) to the given writer
     * instead of the export's writer, so that a format which lines up columns can measure the text before it writes it.
     * A site that writes no binary data as text does not support it.
     */
    default void writeBinaryText(@NotNull DBDContentStorage cs, @NotNull Writer writer) throws IOException {
        writeBinaryText(cs, writer, true);
    }

    /**
     * @param escaped true: the BINARY encoding writes its characters as in a JSON string; false: as they are, for a format
     *                with escapes of its own
     */
    default void writeBinaryText(@NotNull DBDContentStorage cs, @NotNull Writer writer, boolean escaped) throws IOException {
        throw new UnsupportedOperationException("The export site writes no binary data as text"); //$NON-NLS-1$
    }

    @NotNull
    String getOutputEncoding();

}