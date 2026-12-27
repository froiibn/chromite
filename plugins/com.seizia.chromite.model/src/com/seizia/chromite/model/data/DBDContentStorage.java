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

package com.seizia.chromite.model.data;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;

/**
 * Content storage
 *
 * @author Serge Rider
 */
public interface DBDContentStorage {

    @NotNull
    InputStream getContentStream() throws IOException;

    @NotNull
    Reader getContentReader() throws IOException;

    /**
     * The length in the storage's own unit: characters of a text held in memory, bytes of a file or of binary data, -1 if unknown.
     * The bytes of {@link #getContentStream} and the characters of {@link #getContentReader} can be more or fewer.
     */
    long getContentLength() throws IOException;

    @NotNull
    String getCharset();

    @NotNull
    DBDContentStorage cloneStorage(@NotNull DBRProgressMonitor monitor) throws IOException;

    void release();

}