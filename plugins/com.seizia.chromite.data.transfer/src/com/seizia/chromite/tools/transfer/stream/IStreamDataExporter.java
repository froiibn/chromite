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
 * - 2026-12-29 Chromite: 결과의 열이 어느 테이블의 어떤 열인지 쓰는 형식을 물을 수 있게 함({@link #usesTableColumns}) (작업 1169,
 *   docs/chromite/swing-data-transfer.md "SQL 내보내기가 빼는 열")
 * - 2026-12-29 Chromite: 읽지 않은 값을 스스로 쓰는 형식을 물을 수 있게 함({@link #writesUnreadValues}) (작업 1190,
 *   docs/chromite/swing-data-transfer.md "읽지 않은 값")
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

    /**
     * Whether the file depends on which table column each column of a query is. For drivers that don't tell it (SQL Server,
     * Oracle), that can take reading the metadata of the tables.
     */
    default boolean usesTableColumns() {
        return false;
    }

    /**
     * Whether the rows may have an {@link UnreadValue}. Other formats get its text.
     */
    default boolean writesUnreadValues() {
        return false;
    }

    void exportFooter(DBRProgressMonitor monitor)
        throws DBException, IOException;

    void dispose() throws IOException;

}
