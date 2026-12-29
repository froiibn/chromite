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
package com.seizia.chromite.runtime.qm;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.qm.*;
import com.seizia.chromite.model.qm.filters.QMCursorFilter;
import com.seizia.chromite.model.qm.meta.*;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StringUtils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * QMController default implementation
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: {@link QMTransactionTracker}(DB가 말한 세션의 트랜잭션 상태)를 수집기 다음에 등록. 수집기가 기록한 실행을
 *   추적기가 읽으므로 순서가 중요하다 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-12-29 세션을 연 것을 기록하지 못하면 오류로 남김: 그 뒤 세션의 기록이 없다 (작업 1296, docs/chromite/idle-transactions.md
 *   "앱의 기록이 없을 때")
 */
public class QMRegistryImpl implements QMRegistry {

    private static final Log log = Log.getLog(QMRegistryImpl.class);

    private QMLogFileWriter logWriter;
    private QMExecutionHandler defaultHandler;
    private QMMCollectorImpl metaHandler;
    private QMTransactionTracker transactionTracker;
    private final List<QMExecutionHandler> handlers = new ArrayList<>();
    private QMEventBrowser eventBrowser;
    private final DefaultEventBrowser defaultEventBrowser = new DefaultEventBrowser();

    public QMRegistryImpl(boolean useLogWriter) {
        defaultHandler = (QMExecutionHandler) Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class[]{ QMExecutionHandler.class },
            new NotifyInvocationHandler());

        metaHandler = new QMMCollectorImpl();
        registerHandler(metaHandler);
        transactionTracker = new QMTransactionTracker();
        registerHandler(transactionTracker);

        if (useLogWriter) {
            this.logWriter = new QMLogFileWriter();
            this.registerMetaListener(logWriter);
        }
    }

    public void dispose() {
        if (this.logWriter != null) {
            this.unregisterMetaListener(logWriter);
            this.logWriter.dispose();
            this.logWriter = null;
        }

        if (metaHandler != null) {
            unregisterHandler(metaHandler);
            metaHandler.dispose();
            metaHandler = null;
        }
        if (transactionTracker != null) {
            unregisterHandler(transactionTracker);
            transactionTracker = null;
        }

        synchronized (handlers) {
            if (!handlers.isEmpty()) {
                log.warn("Some QM handlers are still registered: " + handlers);
                handlers.clear();
            }
        }
      	defaultHandler = null;
    }

    public void flushPendingEvents() {
        if (metaHandler != null) {
            metaHandler.flushPendingEvents();
        }
    }

    @NotNull
    @Override
    public QMMCollector getMetaCollector()
    {
        return metaHandler;
    }

    /**
     * What the databases last said about the transactions of the execution contexts; null after {@link #dispose}.
     */
    @Nullable
    public QMTransactionTracker getTransactionTracker() {
        return transactionTracker;
    }

    @NotNull
    @Override
    public QMExecutionHandler getDefaultHandler() {
        return defaultHandler;
    }

    @NotNull
    @Override
    public synchronized QMEventBrowser getEventBrowser(boolean currentSessionOnly) {
        if (currentSessionOnly) {
            return defaultEventBrowser;
        }
        if (eventBrowser == null) {
            eventBrowser = GeneralUtils.adapt(this, QMEventBrowser.class);
            if (eventBrowser == null) {
                // Default browser
                this.eventBrowser = defaultEventBrowser;
            }
        }

        return eventBrowser;
    }

    @Override
    public void registerHandler(@NotNull QMExecutionHandler handler) {
        synchronized (handlers) {
            handlers.add(handler);
        }
    }

    @Override
    public void unregisterHandler(@NotNull QMExecutionHandler handler) {
        synchronized (handlers) {
            if (!handlers.remove(handler)) {
                log.warn("QM handler '" + handler + "' isn't registered within QM controller");
            }
        }
    }

    @Override
    public void registerMetaListener(@NotNull QMMetaListener metaListener)
    {
        metaHandler.addListener(metaListener);
    }

    @Override
    public void unregisterMetaListener(@NotNull QMMetaListener metaListener) {
        if (metaHandler != null) {
            metaHandler.removeListener(metaListener);
        }
    }

    List<QMExecutionHandler> getHandlers()
    {
        synchronized (handlers) {
            return handlers;
        }
    }

    private class NotifyInvocationHandler implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args)
        {
            try {
                if (method.getReturnType() == Void.TYPE && method.getName().startsWith("handle")) {
                    QMExecutionHandler[] handlersCopy;
                    synchronized (handlers) {
                        handlersCopy = handlers.toArray(new QMExecutionHandler[0]);
                    }
                    for (QMExecutionHandler handler : handlersCopy) {
                        try {
                            method.invoke(handler, args);
                        } catch (InvocationTargetException e) {
                            String message = "Error notifying QM handler '" + handler.getHandlerName() + "'";
                            if (method.getName().equals("handleContextOpen")) {
                                // The session has no record from now on
                                log.error(message, e.getTargetException());
                            } else {
                                log.debug(message, e.getTargetException());
                            }
                        }
                    }

                    return null;
                } else if (method.getName().equals("getHandlerName")) {
                    return "Default";
                } else {
                    return method.invoke(this, args);
                }
            } catch (Throwable e) {
            // just ignore it
            log.debug("Error executing QM method " + method, e);
            return null;
        }
        }

    }

    private class DefaultEventBrowser implements QMEventBrowser {
        @NotNull
        @Override
        public QMEventCursor getQueryHistoryCursor(@NotNull QMCursorFilter cursorFilter) {
            List<QMMetaEvent> pastEvents = metaHandler.getPastEvents();
            Collections.reverse(pastEvents);
            var criteria = cursorFilter.getCriteria();
            var filter = cursorFilter.getFilter();
            if (criteria.getObjectTypes() != null || criteria.getQueryTypes() != null) {
                // Filter by query type and object type
                for (Iterator<QMMetaEvent> iter = pastEvents.iterator(); iter.hasNext(); ) {
                    QMMetaEvent event = iter.next();
                    if (criteria.getObjectTypes() != null) {
                        if (!matchesObjectType(event.getObject(), criteria.getObjectTypes())) {
                            iter.remove();
                            continue;
                        }
                    }
                    if (filter != null && !filter.accept(event)) {
                        iter.remove();
                        continue;
                    }
                    if (criteria.getQueryTypes() != null) {
                        QMMStatementInfo statementInfo = null;
                        if (event.getObject() instanceof QMMStatementInfo) {
                            statementInfo = (QMMStatementInfo) event.getObject();
                        } else if (event.getObject() instanceof QMMStatementExecuteInfo) {
                            statementInfo = ((QMMStatementExecuteInfo) event.getObject()).getStatement();
                        }
                        if (statementInfo != null &&
                            !ArrayUtils.contains(criteria.getQueryTypes(), statementInfo.getPurpose()))
                        {
                            iter.remove();
                        }
                    }
                }
            }
            if (CommonUtils.isEmpty(criteria.getSearchString())) {
                return new QMUtils.ListCursorImpl(pastEvents);
            } else {
                String searchString = criteria.getSearchString().toLowerCase();
                List<QMMetaEvent> filtered = new ArrayList<>();
                for (QMMetaEvent event : pastEvents) {
                    if (StringUtils.containsIgnoreCase(event.getObject().getText(), searchString) &&
                        (filter == null || filter.accept(event)))
                    {
                        filtered.add(event);
                    }
                }
                return new QMUtils.ListCursorImpl(filtered);
            }
        }

        private boolean matchesObjectType(QMMObject object, QMObjectType[] objectTypes) {
            if (object instanceof QMMConnectionInfo)
                return ArrayUtils.contains(objectTypes, QMObjectType.session);
            else if (object instanceof QMMTransactionInfo || object instanceof QMMTransactionSavepointInfo)
                return ArrayUtils.contains(objectTypes, QMObjectType.txn);
            else
                return ArrayUtils.contains(objectTypes, QMObjectType.query);
        }
    }
}
