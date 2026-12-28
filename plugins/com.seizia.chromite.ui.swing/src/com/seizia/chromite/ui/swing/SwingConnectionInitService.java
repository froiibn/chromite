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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DataSourceVariableResolver;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.preferences.ApprovalFingerprint;
import com.seizia.chromite.model.preferences.ConfirmedActionsStore;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ui.UIServiceConnectionInit;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import com.seizia.chromite.ui.swing.internal.ShellCommandMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Asks before a connection runs initialization SQL from its settings before the JDBC connection exists
 * ({@link UIServiceConnectionInit}): the H2 {@code INIT=} URL setting and the H2 connection's bootstrap queries.
 *
 * 설계: SWT 제품은 {@code com.seizia.chromite.core}의 {@code UIServiceConnectionInitImpl}이 이 일을 했는데 Swing 제품에는 그 번들이
 * 없어 서비스가 없었다. 모델은 서비스가 없으면 승인 안 됨으로 보고 연결을 거부했다(안전한 쪽으로 실패, docs/chromite/swt-parity/A-platform.md S10,
 * D-db-specific.md K4). 그래서 같은 서비스를 {@code plugin.xml}의 {@code com.seizia.chromite.service} 확장으로 등록한다.
 * <ul>
 *     <li>묻기: {@link ExecutionApprovalDialog}(셸 명령 승인 #99와 같은 모양, 기본 단추는 취소).</li>
 *     <li>기억: 허용하면 SWT처럼 그 연결(프로젝트·연결 ID·드라이버)·URL·SQL 묶음의 지문을 전역 설정 파일
 *     {@value #APPROVALS_FILE_NAME}에 기록한다. SQL이나 URL이 하나라도 바뀌면 지문이 달라져 다시 묻는다. URL에 비밀번호가 있을 수 있어
 *     지문은 보안 저장소의 키로 만든다({@link ApprovalFingerprint}). 보안 저장소를 쓸 수 없으면 기억하지 않고 매번 묻는다.
 *     키 없이 만든 예전 항목은 더 쓰지 않으므로 처음 확인할 때 모두 지운다.</li>
 *     <li>URL의 비밀번호는 가려서 보인다({@link DataSourceVariableResolver#maskUrl}). SQL은 무엇을 허용하는지 알아야 하므로 비밀번호가 있어도 그대로 보인다.
 *     지문은 가리지 않은 URL로 만들므로 비밀번호가 바뀌면 다시 묻는다.</li>
 *     <li>취소하면 거짓을 돌려주고 모델이 연결을 멈춘다("not approved. Connection cancelled"). 아무것도 실행되지 않는다.</li>
 *     <li>헤드리스 모드에서는 묻지 않고 거부한다(SWT와 같음).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 * - 2026-11-12 예약 실행({@link UnattendedRuns})에서는 묻지 않음: 기억한 승인만 쓰고, 없으면 실행이 실패한다(앱 변경 #104,
 *   docs/chromite/task-scheduling.md "무인 실행")
 * - 2026-12-29 기록하는 지문을 보안 저장소의 키로 만듦. 예전 항목은 지우고 한 번 다시 묻는다
 *   (작업 1185, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 * - 2026-12-29 보이는 URL의 비밀번호를 가림 (작업 1192, 같은 절)
 * - 2026-12-29 예약 실행이 거절한 기록에 SQL 대신 초기화 SQL이 있다는 것만 적음: SQL에 비밀번호가 있을 수 있다 (작업 1200, 같은 절)
 */
public class SwingConnectionInitService implements UIServiceConnectionInit {

    private static final Log log = Log.getLog(SwingConnectionInitService.class);

    private static final String APPROVALS_FILE_NAME = "confirmed_connection_init_scripts.json"; //$NON-NLS-1$
    // Tells the entries from those of earlier versions, whose fingerprint has no key
    private static final String FINGERPRINT_PREFIX = "hmac:"; //$NON-NLS-1$
    private static final Object APPROVALS_LOCK = new Object();

    @Override
    public boolean confirmInitScript(@NotNull DBPDataSourceContainer container, @Nullable String url, @NotNull String script) {
        return confirmInitScripts(container, url, List.of(script));
    }

    @Override
    public boolean confirmInitScripts(@NotNull DBPDataSourceContainer container, @Nullable String url, @NotNull List<String> scripts) {
        List<String> approvedScripts = List.copyOf(scripts);
        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
            return false;
        }
        ConfirmedActionsStore approvals = new ConfirmedActionsStore(DBWorkbench.getPlatform().getGlobalConfigurationFile(APPROVALS_FILE_NAME));
        String key = approvalKey(container, url, approvedScripts);
        try {
            synchronized (APPROVALS_LOCK) {
                approvals.removeIf(action -> !action.startsWith(FINGERPRINT_PREFIX));
                if (key != null && approvals.contains(key)) {
                    return true;
                }
            }
        } catch (DBException e) {
            log.error("Cannot read connection initialization approvals", e);
            return false;
        }
        UnattendedRuns.refuseQuestion(container.getName(), LifecycleMessages.sqlite_ext_queries);
        Map<String, String> context = new LinkedHashMap<>();
        context.put(LifecycleMessages.approval_connection, container.getName());
        List<String> notes = new ArrayList<>();
        if (url != null) {
            String shownUrl = new DataSourceVariableResolver(container, container.getActualConnectionConfiguration()).maskUrl(url);
            context.put(LifecycleMessages.approval_url, shownUrl);
            if (!shownUrl.equals(url)) {
                notes.add(ShellCommandMessages.shell_cmd_masked_note);
            }
        }
        if (key != null) {
            notes.add(LifecycleMessages.init_approval_remember_note);
        }
        notes.add(LifecycleMessages.approval_cancel_note);
        Map<String, String> execution = new LinkedHashMap<>();
        for (int i = 0; i < approvedScripts.size(); i++) {
            String label = approvedScripts.size() > 1
                ? LifecycleMessages.init_approval_script + " " + (i + 1) //$NON-NLS-1$
                : LifecycleMessages.init_approval_script;
            execution.put(label, approvedScripts.get(i));
        }
        boolean approved = ExecutionApprovalDialog.ask(
            LifecycleMessages.init_approval_title,
            LifecycleMessages.init_approval_message,
            LifecycleMessages.approval_allow_connect,
            context,
            execution,
            notes.toArray(String[]::new));
        if (approved && key != null) {
            try {
                synchronized (APPROVALS_LOCK) {
                    approvals.add(key);
                }
            } catch (DBException e) {
                log.error("Cannot save connection initialization approval", e);
                return false;
            }
        }
        return approved;
    }

    /**
     * The entry for the same connection, driver, URL and SQL.
     *
     * @return null if approvals can't be remembered
     */
    @Nullable
    private static String approvalKey(@NotNull DBPDataSourceContainer container, @Nullable String url, @NotNull List<String> scripts) {
        String fingerprint = ApprovalFingerprint.of(JSONUtils.GSON.toJson(new Object[]{
            container.getProject().getAbsolutePath().toAbsolutePath().normalize().toString(),
            container.getId(),
            container.getDriver().getFullId(),
            url,
            scripts
        }));
        return fingerprint == null ? null : FINGERPRINT_PREFIX + fingerprint;
    }
}
