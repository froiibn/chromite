/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.tools.transfer;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.tools.transfer.database.CopiedRowSecurity;
import com.seizia.chromite.tools.transfer.registry.DataTransferProcessorDescriptor;

import java.util.Date;
import java.util.List;

/**
 * Data transfer pipe is tuple of produces and consumer
 *
 * 변경 이력(Chromite):
 * - 2027-01-02 복사하는 테이블의 행 보안({@link #getRowSecurity}): 원본과 대상을 함께 알아야 해서 여기에 둠 (작업 1399,
 *   docs/chromite/swing-data-transfer.md "행 보안이 있는 테이블의 복사")
 */
public class DataTransferPipe {

    private IDataTransferProducer<?> producer;
    private IDataTransferConsumer consumer;
    // Read before the target is prepared, empty when there is nothing to say
    private List<CopiedRowSecurity> rowSecurity = List.of();

    public DataTransferPipe(@Nullable IDataTransferProducer<?> producer, @Nullable IDataTransferConsumer consumer) {
        this.producer = producer;
        this.consumer = consumer;
    }

    @Nullable
    public IDataTransferProducer<?> getProducer() {
        return producer;
    }

    public void setProducer(@Nullable IDataTransferProducer<?> producer) {
        this.producer = producer;
    }

    @Nullable
    public IDataTransferConsumer<?, ?> getConsumer() {
        return consumer;
    }

    public void setConsumer(@Nullable IDataTransferConsumer<?, ?> consumer) {
        this.consumer = consumer;
    }

    @NotNull
    public List<CopiedRowSecurity> getRowSecurity() {
        return rowSecurity;
    }

    public void setRowSecurity(@NotNull List<CopiedRowSecurity> rowSecurity) {
        this.rowSecurity = rowSecurity;
    }

    public void initPipe(@NotNull DataTransferSettings settings, int pipeIndex, int totalPipes) throws DBException {
        if (consumer == null || producer == null) {
            throw new DBException("Empty pipe");
        }
        IDataTransferSettings consumerSettings = settings.getNodeSettings(settings.getConsumer());
        DataTransferProcessorDescriptor processorDescriptor = settings.getProcessor();
        IDataTransferProcessor processor = processorDescriptor == null ? null : processorDescriptor.getInstance();

        IDataTransferConsumer.TransferParameters parameters = new IDataTransferConsumer.TransferParameters(
            processorDescriptor != null && processorDescriptor.isBinaryFormat(),
            processorDescriptor != null && processorDescriptor.isHTMLFormat()
        );
        parameters.orderNumber = pipeIndex;
        parameters.totalConsumers = totalPipes;
        parameters.startTimestamp = new Date();
        consumer.initTransfer(
            producer.getDatabaseObject(),
            consumerSettings,
            parameters,
            processor,
            processor == null ?
                null :
                settings.getProcessorProperties(),
            producer == null ? null : producer.getProject()
        );

    }
}
