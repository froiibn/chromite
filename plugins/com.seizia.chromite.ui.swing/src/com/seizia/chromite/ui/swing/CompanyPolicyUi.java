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

import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;

/**
 * How the company policy ({@link DBPCompanyPolicy}) shows: locked settings, refusals and the message at start.
 *
 * 설계: 정책이 정한 설정은 숨기지 않고 정해진 값을 보인 채 끈다. 사용자가 왜 못 바꾸는지는 도움말 한 줄로만 말하므로, 화면마다 글을 두지 않게
 * 잠그는 일을 한곳에 둔다. 정책이 없으면 이 클래스는 어떤 칸도 바꾸지 않는다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 738, docs/chromite/company-policy.md "사용자에게 보이는 것")
 */
final class CompanyPolicyUi {

    // The component's own tooltip while the policy's is shown
    private static final String OWN_TIP = "Chromite.companyPolicy.ownTip"; //$NON-NLS-1$

    private CompanyPolicyUi() {
    }

    /**
     * Turns a setting off with the policy's tooltip, or gives it its own tooltip back; the caller turns it on again.
     */
    static void setLocked(@NotNull JComponent component, boolean locked) {
        Object ownTip = component.getClientProperty(OWN_TIP);
        if (locked && ownTip == null) {
            component.putClientProperty(OWN_TIP, CommonUtils.notEmpty(component.getToolTipText()));
            component.setToolTipText(ModelMessages.company_policy_locked);
        } else if (!locked && ownTip != null) {
            component.putClientProperty(OWN_TIP, null);
            component.setToolTipText(CommonUtils.nullIfEmpty((String) ownTip));
        }
        if (locked) {
            component.setEnabled(false);
        }
    }

    /**
     * What refuses changing database objects of a read-only connection or with metadata that can't be changed.
     */
    @NotNull
    static String getChangeRefusal(@NotNull DBPDataSourceContainer container) {
        String policyRefusal = DBPCompanyPolicy.getReadOnlyRefusal(container);
        return policyRefusal != null ? policyRefusal : NLS.bind(NavigatorMessages.navigator_change_restricted, container.getName());
    }

    /**
     * Tells once at start that the policy file can't be used, and why. Nothing when it can or there is none.
     */
    static void showUnusable(@Nullable JFrame owner) {
        DBPCompanyPolicy policy = DBPCompanyPolicy.getCurrent();
        if (policy.getError() != null) {
            JOptionPane.showMessageDialog(owner,
                SwingPlatformUI.createMessageComponent(
                    NLS.bind(ModelMessages.company_policy_unusable_start, policy.getFile(), policy.getError())),
                GeneralUtils.getProductName(), JOptionPane.WARNING_MESSAGE);
        }
    }
}
