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

package com.seizia.chromite.tools.transfer.stream;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.transfer.IDataTransferProcessor;

import java.io.IOException;

/**
 * IStreamDataExporter
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 파일에 쓰지 않는 열을 물을 수 있게 함({@link #isColumnWritten}) (작업 1026,
 *   docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 */
public interface IStreamDataExporter extends IDataTransferProcessor {

    void init(IStreamDataExporterSite site)
        throws DBException;

    void exportHeader(DBCSession session)
        throws DBException, IOException;

    void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row)
        throws DBException, IOException;

    /**
     * Whether the rows of the file have this column.
     */
    default boolean isColumnWritten(@NotNull DBDAttributeBinding column) {
        return true;
    }

    void exportFooter(DBRProgressMonitor monitor)
        throws DBException, IOException;

    void dispose() throws IOException;

}
