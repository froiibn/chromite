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

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIConstants;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIFunctionPurpose;
import com.seizia.chromite.model.ai.AIQueryConfirmationRule;
import com.seizia.chromite.model.ai.agent.AIAgentProviders;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolAccessClassifier;
import com.seizia.chromite.model.ai.agent.AIToolAuditLog;
import com.seizia.chromite.model.ai.agent.AIToolCatalog;
import com.seizia.chromite.model.ai.agent.AIToolDecision;
import com.seizia.chromite.model.ai.agent.AIToolOutcome;
import com.seizia.chromite.model.ai.agent.AIToolPermission;
import com.seizia.chromite.model.ai.agent.AIToolPolicy;
import com.seizia.chromite.model.ai.agent.AIToolWrites;
import com.seizia.chromite.model.ai.engine.AIEngineProperties;
import com.seizia.chromite.model.ai.engine.AIModel;
import com.seizia.chromite.model.ai.engine.anthropic.AnthropicProperties;
import com.seizia.chromite.model.ai.engine.chatcompletions.ChatCompletionsProperties;
import com.seizia.chromite.model.ai.engine.chatcompletions.VllmProperties;
import com.seizia.chromite.model.ai.engine.copilot.CopilotAccountAuthenticator;
import com.seizia.chromite.model.ai.engine.copilot.CopilotProperties;
import com.seizia.chromite.model.ai.engine.ollama.OllamaProperties;
import com.seizia.chromite.model.ai.engine.openai.OpenAIProperties;
import com.seizia.chromite.model.ai.tools.AgentTool;
import com.seizia.chromite.model.ai.tools.chat.AIAgentToolSets;
import com.seizia.chromite.model.ai.tools.mcp.AIMcpServer;
import com.seizia.chromite.model.ai.tools.mcp.AIMcpSettings;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBSecurityException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.AiMessages;
import com.seizia.chromite.utils.PrefUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumnModel;
import javax.swing.table.TableRowSorter;
import javax.swing.text.View;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Tools &gt; Options &gt; Chromite Agent: providers, the tool policy, the confirmation rules of the query window's {@code @ai} command,
 * the local MCP server and the audit log.
 *
 * 설계:
 * <ul>
 *     <li>Providers: 제공자별 API 키·주소·기본 모델. 키는 OS 보안 저장소에만 저장하고({@link AIAgentProviders#saveProperties}) 화면에 다시 보이지 않는다
 *     (입력란은 비어 있고 "저장됨" 안내만 보인다). 보안 저장소가 키를 저장하지 못하면 그 이유를 따로 알리고 아무것도 저장하지 않는다.
 *     Test는 저장하지 않은 값으로 모델 목록을 받아 본다(작업 스레드, 제공자에 요청 1번). vLLM은 이어서 그 모델로 도구 호출이 되는지 확인하고
 *     ({@link AIAgentProviders#checkToolCalls}, 요청 1번 더), 안 되면 Test 줄에 짧게 알리고 그 아래 입력란 폭으로 줄 바꾼 글에 서버를 띄우는 방법을 보인다
 *     (긴 글이 한 줄 상태 글에 들어가면 모든 양식이 그 폭으로 늘어난다). Test의 도구 호출 확인 결과는 채팅의 "도구 없음" 방식을 정한다
 *     ({@link AIAgentToolSets#setToolsOff}, 측정한 사실이라 [저장]을 기다리지 않음).
 *     제공자마다 채팅의 도구 묶음(자동/최소/핵심/전체, {@link AIAgentToolSets})을 고르는 값이 있고, Ollama·vLLM은 컨텍스트 크기(토큰)도 적는다
 *     (자동 묶음과 보내기 전 크기 확인에 씀, vLLM은 Test가 모델 목록의 크기로 빈 칸을 채움). 둘 다 값이라 [저장]에서 저장한다.</li>
 *     <li>Policy: {@link AIToolPolicy}의 규칙 사본을 고치고 페이지의 [저장]에서 한 번에 저장한다. "실제 권한" 열은 저장 전 사본으로 실행기와 같은 판정
 *     ({@link AIToolPolicy#resolve(AIToolPolicy.Settings, DBPDataSourceContainer, AIFunctionDescriptor, AIToolAccess)})을 해서 보인다.
 *     운영 연결 규칙과 읽기 전용 연결 규칙은 맨 위에 늘 보인다.</li>
 *     <li>@ai 명령: 쿼리 창 스크립트의 {@code @ai}가 만든 SQL을 실행하기 전 묻는 규칙(모델의 {@code AIUtils.confirmExecutionIfNeeded},
 *     플랫폼 설정 저장소의 {@code AIConstants.AI_CONFIRM_*}). 화면은 모델과 같은 읽기(값이 없거나 틀리면 "실행 전 확인")로 보이므로 손대지 않은
 *     설정은 지금 동작 그대로다. 등록된 기본값이 없어 SWT보다 엄격하고(SWT는 조회를 묻지 않음), 이 화면은 기본값을 바꾸지 않는다(결정 D50).
 *     고를 수 있는 값은 SWT 설정 화면과 같다(자동 커밋 끄기는 데이터 변경만, 모델도 그 키만 봄). 콤보라 [저장]에서 저장한다.</li>
 *     <li>MCP server: 켜기는 토글이라 누를 때 {@link AIMcpSettings}로 저장하고(서버가 바로 시작·중지), 포트는 [저장]에서 저장한다. 토큰 다시
 *     만들기는 즉시 하고(되돌릴 수 없으므로 묻는다), 토큰은 기본으로 가려 보인다.</li>
 *     <li>저장 표준(Options): 제공자마다, 권한 정책, MCP 포트가 칸({@link OptionsSaving.Part})이다. 키를 입력하거나 [키 지우기]를 누르면 값이
 *     바뀐 것이고 [저장]에서 저장한다. Test는 저장하지 않은 화면 값을 쓴다.</li>
 *     <li>Audit log: {@link AIToolAuditLog#readRecent} 최근 기록을 작업 스레드에서 읽어 표로 보이고 클라이언트·결과·글자로 거른다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "2단계")
 * - 2026-11-07 OS 보안 저장소 실패 안내({@code ai_options_save_failed_secure_storage})
 * - 2026-11-07 탭 이름을 Chromite Agent로 바꾼 데 맞춰 주석을 고침(docs/chromite/ai-agent.md "명칭")
 * - 2026-11-08 Tool Policy 탭에 "도구를 모두 보냄" 설정(docs/chromite/ai-agent.md "요청 크기")
 * - 2026-11-08 감사 기록의 고정 문구·형식 열(시각·클라이언트·분류·정책·결과)을 가장 긴 문구에 맞춤: "Chromite Agent"가 "Chro…"로 잘렸다
 *   (docs/chromite/swing-followup-fixes.md "작은 화면 수정")
 * - 2026-11-08 MCP 토큰 다시 만들기 확인은 다시 만들기 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 Providers 양식은 자기 폭을 지킴: 넓어진 Options 창에서 입력란이 오른쪽 끝까지 늘어나던 것(app round 1 #8,
 *   docs/chromite/swing-options.md "목록, 찾기, 페이지 열기")
 * - 2026-11-11 Google Gemini·vLLM 양식(vLLM의 키는 선택), Test의 도구 호출 확인(app round 2 #34, #35, docs/chromite/ai-agent.md "Chat Completions 엔진")
 * - 2026-11-12 OK 대신 Options 저장 표준: 칸마다 바뀐 수·저장·되돌리기, 토글은 바로 저장, 저장 실패는 페이지 아래 줄에(앱 변경 #59,
 *   docs/chromite/swing-options.md "옵션 화면 모양과 저장 (#59)")
 * - 2026-11-12 경고 글자는 아이콘 색 대신 글자용 경고 색 {@code Chromite.status.warningForeground}(앱 변경 #55: 밝은 테마의 경고 색 #FFAF0F는
 *   흰 바탕에서 1.8:1) (docs/chromite/design-spec.md "적용 현황 — 글자 선명도와 대비")
 * - 2026-11-12 Providers 양식에 도구 묶음·컨텍스트 크기, Test 결과로 도구 없음 방식을 정함. Tool Policy의 "도구를 모두 보냄"을 지움(묶음의
 *   "전체"가 대신함) (앱 변경 #64, docs/chromite/ai-agent.md "도구 묶음")
 * - 2026-11-12 MCP 서버 설명을 줄 바꾸는 글({@link WrappingNote})로: 한 줄 라벨이 영어(모든 배율)·한국어 100%에서 잘렸다(앱 변경 #71 b,
 *   docs/chromite/swing-options.md "잘리던 한 줄 안내")
 * - 2026-11-12 Tool Policy 표의 실제 권한: 늘 확인하는 도구({@link AIFunctionDescriptor#isAlwaysConfirmed()})는 막히지 않으면 "늘 확인".
 *   rollbackTransaction이 "읽기 / 자동 실행"으로 보였다(앱 변경 #71 g, docs/chromite/ai-agent.md "권한 정책")
 * - 2026-11-13 권한 정책의 규칙 안내를 HTML 라벨 대신 아이콘과 {@link WrappingNote}로({@link WrappingNote#withIcon}): 옵션 창 최소 폭에서
 *   Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다(앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-15 Tool Policy 표: 호출마다 분류하는 도구(changeSchema, runSql 등)가 자동 실행이어도 위험한 호출은 물으면 그렇게 보임
 *   (도구 정리, docs/chromite/ai-agent.md "정책 옮기기")
 * - 2026-11-15 감사 기록: 도구 열에 합친 도구의 작업을 붙이고, 글자 거르기가 옛 ID의 기록을 지금 ID로도 찾음(옛 기록은 옛 ID 그대로)
 *   (도구 정리, docs/chromite/ai-agent.md "감사 기록")
 * - 2026-11-16 컨텍스트 크기 칸이 숫자만 받음({@link NumberInputFilter}, 앱 변경 #142). 쉼표를 지우던 읽기도 없앰(쉼표가 들어오지 않음)
 * - 2026-12-04 감사 기록의 글자 거르기가 옛 ID의 기록을 지금 ID로 찾던 것을 지움(26.2.0에서 별칭이 없어짐). 옛 기록은 옛 ID로 찾는다
 *   (docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-15 @ai 명령 탭: 조회·데이터 변경·구조 변경·기타 문장의 실행 확인 규칙, 기본값은 그대로(앱 변경 393, P48·D50,
 *   docs/chromite/swing-sql-exec-safety.md "@ai 명령의 확인 규칙")
 * - 2026-12-25 GitHub Copilot 양식: 토큰 칸과 로그인 단추, 주소 칸 없음 (작업 36, docs/chromite/copilot-provider.md "화면")
 * - 2026-12-26 실제 권한이 쓰는 대상도 봄: 쓰기 전에 연결 이름을 입력하게 하는 연결 유형의 자동 실행은 물음으로 보임 (작업 721)
 * - 2026-12-26 회사 정책이 허용하지 않은 제공자, 도구 권한의 상한, 끈 MCP 서버를 잠가 보임 (작업 739, docs/chromite/company-policy.md)
 * - 2026-12-26 실제 권한이 호출마다 분류하는 도구의 쓰기·위험 호출도 판정해 보임: 막히는 호출도 "확인"으로 보였다. 규칙 줄은 폭에 맞춰 줄을 바꿈
 *   (작업 762, docs/chromite/ai-agent.md "설정과 판정 순서")
 */
final class AiOptionsPage extends JPanel {

    private static final Log log = Log.getLog(AiOptionsPage.class);
    private static final int AUDIT_LIMIT = 2000;

    private final List<ProviderForm> providerForms = new ArrayList<>();
    private final PolicyTab policyTab = new PolicyTab();
    private final CommandRulesTab commandRulesTab = new CommandRulesTab();
    private final McpTab mcpTab = new McpTab();

    AiOptionsPage() {
        super(new BorderLayout());
        setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(AiMessages.ai_options_providers, createProvidersTab());
        tabs.addTab(AiMessages.ai_options_policy, policyTab);
        tabs.addTab(AiMessages.ai_options_command, commandRulesTab);
        tabs.addTab(AiMessages.ai_options_mcp, mcpTab);
        tabs.addTab(AiMessages.ai_options_audit, new AuditTab());
        add(tabs, BorderLayout.CENTER);
    }

    /**
     * The blocks the page's Save writes: each provider, the tool policy, the @ai command rules, the MCP port.
     */
    @NotNull
    List<OptionsSaving.Part> getParts() {
        List<OptionsSaving.Part> parts = new ArrayList<>(providerForms);
        parts.add(policyTab);
        parts.add(commandRulesTab);
        parts.add(mcpTab);
        return parts;
    }

    //////////////////////////////////////////////////////////
    // Providers

    @NotNull
    private JComponent createProvidersTab() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JLabel note = new JLabel(AiMessages.ai_options_providers_note);
        note.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        note.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(note);
        for (String engineId : AIAgentProviders.PROVIDERS) {
            ProviderForm form = new ProviderForm(engineId);
            providerForms.add(form);
            panel.add(Box.createVerticalStrut(12));
            form.setAlignmentX(LEFT_ALIGNMENT);
            panel.add(form);
        }
        // One label column for all forms, so their fields line up
        int labelWidth = 0;
        for (ProviderForm form : providerForms) {
            for (JLabel label : form.labels) {
                labelWidth = Math.max(labelWidth, label.getPreferredSize().width);
            }
        }
        for (ProviderForm form : providerForms) {
            for (JLabel label : form.labels) {
                label.setPreferredSize(new Dimension(labelWidth, label.getPreferredSize().height));
            }
        }
        // The forms keep their preferred width (fields of 28 columns) instead of stretching across a wide Options page
        JPanel column = new JPanel(new BorderLayout());
        column.add(panel, BorderLayout.WEST);
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(column, BorderLayout.NORTH);
        JScrollPane scrollPane = new JScrollPane(wrapper);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        return scrollPane;
    }

    /**
     * The settings of one provider: key (not for Ollama; optional for vLLM; a GitHub token for Copilot), address (not for
     * Copilot), default model, Test.
     */
    private static final class ProviderForm extends JPanel implements OptionsSaving.Part {
        private final String engineId;
        // Whether the company policy lets the user use the provider
        private final boolean allowed;
        // The saved address and model, to count and revert the changes
        private String savedUrl = ""; //$NON-NLS-1$
        private String savedModel = ""; //$NON-NLS-1$
        private String savedContext = ""; //$NON-NLS-1$
        private AIAgentToolSets.ToolSet savedToolSet;
        private final JComboBox<AIAgentToolSets.ToolSet> toolSetCombo = new JComboBox<>(AIAgentToolSets.ToolSet.values());
        // Ollama and vLLM only: the size the Automatic tool set and the size check use
        private final JTextField contextField = new JTextField(8);
        private final JPasswordField keyField = new JPasswordField(28);
        private final JButton removeKeyButton = new JButton(AiMessages.ai_options_remove_key);
        private final JTextField urlField = new JTextField(28);
        private final JComboBox<String> modelCombo = new JComboBox<>();
        private final JButton testButton = new JButton(AiMessages.ai_options_test);
        private final JLabel statusLabel = new JLabel(" "); //$NON-NLS-1$
        // Why tool calls do not work, wrapped at the width of the fields; hidden otherwise
        private final JTextArea warningArea = new JTextArea() {
            @Override
            public Dimension getPreferredSize() {
                int width = urlField.getPreferredSize().width;
                View view = getUI().getRootView(this);
                view.setSize(width, Integer.MAX_VALUE);
                Insets insets = getInsets();
                return new Dimension(width, (int) Math.ceil(view.getPreferredSpan(View.Y_AXIS)) + insets.top + insets.bottom);
            }
        };
        private final List<JLabel> labels = new ArrayList<>();
        private boolean hasKey;
        private boolean removeKey;

        ProviderForm(@NotNull String engineId) {
            super(new GridBagLayout());
            this.engineId = engineId;
            this.allowed = AIAgentProviders.getAllowedProviders().contains(engineId);
            setBorder(BorderFactory.createTitledBorder(AIAgentProviders.getLabel(engineId)));
            modelCombo.setEditable(true);
            NumberInputFilter.install(contextField, false);
            load();

            int row = 0;
            if (!engineId.equals(AIAgentProviders.OLLAMA)) {
                JPanel keyRow = new JPanel(new BorderLayout(6, 0));
                keyRow.add(keyField, BorderLayout.CENTER);
                keyRow.add(removeKeyButton, BorderLayout.EAST);
                row = addRow(row, engineId.equals(AIAgentProviders.VLLM) ? AiMessages.ai_options_api_key_optional
                    : engineId.equals(AIAgentProviders.COPILOT) ? AiMessages.ai_copilot_token : AiMessages.ai_options_api_key, keyRow);
            }
            if (!engineId.equals(AIAgentProviders.COPILOT)) {
                row = addRow(row, engineId.equals(AIAgentProviders.OLLAMA) ? AiMessages.ai_options_host
                    : engineId.equals(AIAgentProviders.OPENAI) ? AiMessages.ai_options_base_url_openai : AiMessages.ai_options_base_url, urlField);
            } else if (CopilotAccountAuthenticator.isAvailable()) {
                JButton signInButton = new JButton(AiMessages.ai_copilot_sign_in);
                signInButton.addActionListener(e -> {
                    String token = CopilotSetup.signIn(this);
                    if (token != null) {
                        keyField.setText(token);
                    }
                });
                JPanel signInRow = new JPanel(new BorderLayout());
                signInRow.add(signInButton, BorderLayout.WEST);
                row = addRow(row, null, signInRow);
            }
            row = addRow(row, AiMessages.ai_options_model, modelCombo);
            if (hasContextSize()) {
                JPanel contextRow = new JPanel(new BorderLayout());
                contextRow.add(contextField, BorderLayout.WEST);
                row = addRow(row, AiMessages.ai_options_context_size, contextRow);
            }
            toolSetCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                    if (value instanceof AIAgentToolSets.ToolSet set) {
                        setText(describeToolSet(set));
                    }
                    return this;
                }
            });
            toolSetCombo.setToolTipText(AiMessages.ai_options_tool_set_tip);
            row = addRow(row, AiMessages.ai_options_tool_set, toolSetCombo);
            JPanel testRow = new JPanel(new BorderLayout(8, 0));
            testRow.add(testButton, BorderLayout.WEST);
            statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            testRow.add(statusLabel, BorderLayout.CENTER);
            row = addRow(row, null, testRow);
            warningArea.setEditable(false);
            warningArea.setLineWrap(true);
            warningArea.setWrapStyleWord(true);
            warningArea.setOpaque(false);
            warningArea.setBorder(BorderFactory.createEmptyBorder());
            warningArea.setFont(statusLabel.getFont());
            warningArea.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.warningForeground"); //$NON-NLS-1$
            warningArea.setVisible(false);
            // No label cell, so the hidden row takes no space
            GridBagConstraints warning = new GridBagConstraints();
            warning.gridx = 1;
            warning.gridy = row;
            warning.anchor = GridBagConstraints.WEST;
            warning.insets = new Insets(0, 6, 3, 8);
            add(warningArea, warning);

            // Remove key changes the value (the saved key goes with Save), as a typed key does
            removeKeyButton.addActionListener(e -> {
                removeKey = true;
                hasKey = false;
                keyField.setText(""); //$NON-NLS-1$
                updateKeyPlaceholder();
            });
            testButton.addActionListener(e -> test());
            if (!allowed) {
                CompanyPolicyUi.setAllLocked(this);
            }
        }

        @NotNull
        @Override
        public String getName() {
            return AIAgentProviders.getLabel(engineId);
        }

        /**
         * A typed key or a removed key, the address and the model.
         */
        @Override
        public int getChangeCount() {
            int count = keyField.getPassword().length > 0 || removeKey ? 1 : 0;
            count += urlField.getText().trim().equals(savedUrl) ? 0 : 1;
            count += contextField.getText().trim().equals(savedContext) ? 0 : 1;
            count += toolSetCombo.getSelectedItem() == savedToolSet ? 0 : 1;
            return count + (getModel().equals(savedModel) ? 0 : 1);
        }

        // Servers of one's own, whose context size Chromite can't know (hosted models have their own size or a large one)
        private boolean hasContextSize() {
            return engineId.equals(AIAgentProviders.OLLAMA) || engineId.equals(AIAgentProviders.VLLM);
        }

        @NotNull
        private static String describeToolSet(@NotNull AIAgentToolSets.ToolSet set) {
            return switch (set) {
                case AUTOMATIC -> AiMessages.ai_options_tool_set_automatic;
                case MINIMAL -> NLS.bind(AiMessages.ai_options_tool_set_minimal, countTools(set));
                case CORE -> NLS.bind(AiMessages.ai_options_tool_set_core, countTools(set));
                case ALL -> NLS.bind(AiMessages.ai_options_tool_set_all, countTools(set));
            };
        }

        private static int countTools(@NotNull AIAgentToolSets.ToolSet set) {
            return (int) AIToolCatalog.getTools(AIFunctionPurpose.TOOL).stream().filter(t -> AIAgentToolSets.isMember(t, set)).count();
        }

        @NotNull
        private String getModel() {
            return CommonUtils.toString(modelCombo.getEditor().getItem(), "").trim(); //$NON-NLS-1$
        }

        private int addRow(int row, @Nullable String label, @NotNull JComponent field) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(3, 6, 3, 8);
            c.gridx = 0;
            JLabel labelComponent = new JLabel(label == null ? "" : label); //$NON-NLS-1$
            labels.add(labelComponent);
            add(labelComponent, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            add(field, c);
            return row + 1;
        }

        private void load() {
            try {
                AIEngineProperties properties = AIAgentProviders.copyProperties(engineId);
                switch (properties) {
                    case AnthropicProperties anthropic -> {
                        hasKey = !CommonUtils.isEmpty(anthropic.getApiKey());
                        urlField.setText(anthropic.getBaseUrl());
                    }
                    case OpenAIProperties openAI -> {
                        hasKey = !CommonUtils.isEmpty(openAI.getToken());
                        urlField.setText(openAI.getBaseUrl());
                    }
                    case OllamaProperties ollama -> urlField.setText(CommonUtils.notEmpty(ollama.getHostname()));
                    case CopilotProperties copilot -> hasKey = !CommonUtils.isEmpty(copilot.getGitHubToken());
                    case ChatCompletionsProperties chat -> {
                        hasKey = !CommonUtils.isEmpty(chat.getApiKey());
                        urlField.setText(CommonUtils.notEmpty(chat.getEffectiveBaseUrl()));
                    }
                    default -> {
                    }
                }
                Integer contextSize = hasContextSize() ? properties.getContextWindowSize() : null;
                // As saved, even a size the field would not take (edited settings): it can be corrected, and Save says it is invalid
                NumberInputFilter.setText(contextField, contextSize == null ? "" : contextSize.toString()); //$NON-NLS-1$
                List<String> models = new ArrayList<>(AIAgentProviders.getSuggestedModels(engineId));
                modelCombo.setModel(new DefaultComboBoxModel<>(models.toArray(String[]::new)));
                modelCombo.setSelectedItem(properties.getModel());
            } catch (Exception e) {
                log.warn("Can't read the settings of " + engineId, e);
            }
            if (engineId.equals(AIAgentProviders.OLLAMA)) {
                urlField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "http://localhost:11434"); //$NON-NLS-1$
            } else if (engineId.equals(AIAgentProviders.VLLM)) {
                urlField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, VllmProperties.EXAMPLE_BASE_URL);
                contextField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT,
                    NLS.bind(AiMessages.ai_options_context_size_assumed, AIAgentProviders.getContextTokens(engineId)));
            }
            toolSetCombo.setSelectedItem(AIAgentToolSets.getToolSet(engineId));
            keyField.setText(""); //$NON-NLS-1$
            removeKey = false;
            savedUrl = urlField.getText().trim();
            savedModel = getModel();
            savedContext = contextField.getText().trim();
            savedToolSet = (AIAgentToolSets.ToolSet) toolSetCombo.getSelectedItem();
            updateKeyPlaceholder();
        }

        private void updateKeyPlaceholder() {
            keyField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT,
                hasKey ? AiMessages.ai_options_key_saved
                    : engineId.equals(AIAgentProviders.COPILOT) ? AiMessages.ai_copilot_token_kind : AiMessages.ai_options_key_none);
            removeKeyButton.setEnabled(hasKey && allowed);
            keyField.repaint();
        }

        /**
         * The saved settings with the form's values (the key only if one was typed).
         */
        @NotNull
        private AIEngineProperties createProperties() throws Exception {
            AIEngineProperties properties = AIAgentProviders.copyProperties(engineId);
            String key = new String(keyField.getPassword()).trim();
            String url = urlField.getText().trim();
            String model = CommonUtils.toString(modelCombo.getEditor().getItem(), "").trim(); //$NON-NLS-1$
            switch (properties) {
                case AnthropicProperties anthropic -> {
                    if (!key.isEmpty() || removeKey) {
                        anthropic.setApiKey(key.isEmpty() ? null : key);
                    }
                    anthropic.setBaseUrl(url.isEmpty() || url.equals(AnthropicProperties.DEFAULT_BASE_URL) ? null : url);
                }
                case OpenAIProperties openAI -> {
                    if (!key.isEmpty() || removeKey) {
                        openAI.setToken(key.isEmpty() ? null : key);
                    }
                    openAI.setBaseUrl(url.isEmpty() ? null : url);
                }
                case OllamaProperties ollama -> {
                    ollama.setHostname(url.isEmpty() ? null : url);
                    // Ollama needs a size (it is sent as num_ctx): an empty field keeps the saved one
                    Integer contextSize = parseContextSize();
                    if (contextSize != null) {
                        ollama.setContextWindowSize(contextSize);
                    }
                }
                case ChatCompletionsProperties chat -> {
                    if (!key.isEmpty() || removeKey) {
                        chat.setApiKey(key.isEmpty() ? null : key);
                    }
                    chat.setBaseUrl(url.isEmpty() || url.equals(chat.getDefaultBaseUrl()) ? null : url);
                    if (hasContextSize()) {
                        chat.setContextWindowSize(parseContextSize());
                    }
                }
                case CopilotProperties copilot -> {
                    if (!key.isEmpty() || removeKey) {
                        copilot.setGitHubToken(key);
                    }
                }
                default -> {
                }
            }
            if (!model.isEmpty()) {
                properties.setModel(model);
            }
            return properties;
        }

        // The typed context size (digits only, NumberInputFilter); null when empty. 0, a size too large for an int or an
        // invalid saved value can't be saved
        @Nullable
        private Integer parseContextSize() {
            String text = contextField.getText().trim();
            if (text.isEmpty()) {
                return null;
            }
            int size = CommonUtils.toInt(text, -1);
            if (size <= 0) {
                throw new IllegalArgumentException(NLS.bind(AiMessages.ai_options_context_size_invalid, text));
            }
            return size;
        }

        private void test() {
            AIEngineProperties properties;
            try {
                properties = createProperties();
            } catch (Exception e) {
                statusLabel.setText(NLS.bind(AiMessages.ai_options_test_failed, e.getMessage()));
                return;
            }
            if (properties instanceof CopilotProperties copilot && copilot.getGitHubToken() != null && !CopilotSetup.ensureRuntime(this)) {
                return;
            }
            testButton.setEnabled(false);
            statusLabel.setText(AiMessages.ai_options_testing);
            new AbstractJob("Test AI provider") { //$NON-NLS-1$
                @NotNull
                @Override
                protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                    List<AIModel> models = null;
                    String error = null;
                    String noTools = null;
                    try {
                        models = AIAgentProviders.loadModels(monitor, engineId, properties);
                        noTools = AIAgentProviders.checkToolCalls(monitor, engineId, properties);
                        // A measured fact, not a value of the form: the chat sends no tools to this model until a Test finds tool calls
                        AIAgentToolSets.setToolsOff(engineId, properties.getModel(), noTools != null);
                    } catch (Exception e) {
                        error = CommonUtils.notEmpty(e.getMessage());
                    }
                    List<String> result = models == null ? null : models.stream().map(AIModel::name).toList();
                    Integer modelContext = models == null ? null : models.stream()
                        .filter(m -> m.name().equals(properties.getModel()) && m.contextWindowSize() != null)
                        .map(AIModel::contextWindowSize).findFirst().orElse(null);
                    String failure = error;
                    String toolsFailure = noTools;
                    SwingUtilities.invokeLater(() -> {
                        if (modelContext != null && hasContextSize() && contextField.getText().isBlank()) {
                            // vLLM tells the model's max-model-len: the field the user would otherwise have to look up
                            contextField.setText(modelContext.toString());
                        }
                        testButton.setEnabled(true);
                        warningArea.setText(CommonUtils.notEmpty(toolsFailure));
                        warningArea.setVisible(failure == null && toolsFailure != null);
                        revalidate();
                        if (failure != null) {
                            statusLabel.setText(NLS.bind(AiMessages.ai_options_test_failed, failure));
                            statusLabel.setToolTipText(failure);
                            if (result == null) {
                                return;
                            }
                        } else if (toolsFailure != null) {
                            statusLabel.setText(NLS.bind(AiMessages.ai_options_test_no_tools, result.size()));
                            statusLabel.setToolTipText(null);
                        } else {
                            statusLabel.setText(NLS.bind(AiMessages.ai_options_test_ok, result.size()));
                            statusLabel.setToolTipText(null);
                        }
                        Object selected = modelCombo.getEditor().getItem();
                        List<String> all = new ArrayList<>(AIAgentProviders.getSuggestedModels(engineId));
                        for (String model : result) {
                            if (!all.contains(model)) {
                                all.add(model);
                            }
                        }
                        modelCombo.setModel(new DefaultComboBoxModel<>(all.toArray(String[]::new)));
                        modelCombo.setSelectedItem(selected);
                        AiAssistantPanel.rememberModels(engineId, result);
                    });
                    return Status.OK_STATUS;
                }
            }.schedule();
        }

        /**
         * Saves the form; a secure storage failure keeps its own text (the details alone don't tell that nothing went to a file).
         * The values are read again afterwards: a saved key shows as saved, the field empty.
         */
        @Override
        public void save() throws Exception {
            try {
                AIAgentProviders.saveProperties(engineId, createProperties());
            } catch (DBSecurityException e) {
                throw new DBSecurityException(NLS.bind(AiMessages.ai_options_save_failed_secure_storage, getName()), e);
            }
            if (toolSetCombo.getSelectedItem() instanceof AIAgentToolSets.ToolSet set) {
                AIAgentToolSets.setToolSet(engineId, set);
            }
            load();
        }

        @Override
        public void revert() {
            load();
        }
    }

    //////////////////////////////////////////////////////////
    // Policy

    /**
     * Rule choices of the policy table and the class combos; INHERIT removes the rule.
     */
    private enum Choice {
        INHERIT(null), AUTO(AIToolPermission.AUTO), CONFIRM(AIToolPermission.CONFIRM), BLOCKED(AIToolPermission.BLOCKED);

        @Nullable
        private final AIToolPermission permission;

        Choice(@Nullable AIToolPermission permission) {
            this.permission = permission;
        }

        /**
         * What a rule amounts to under the company policy's limit.
         */
        @NotNull
        static Choice of(@Nullable String value, @Nullable AIToolPermission limit) {
            Choice choice = of(value);
            return limit == AIToolPermission.BLOCKED ? BLOCKED : limit == AIToolPermission.CONFIRM && choice == AUTO ? CONFIRM : choice;
        }

        /**
         * The choices that have an effect under the company policy's limit.
         */
        @NotNull
        static Choice[] values(@Nullable AIToolPermission limit) {
            return limit == null ? values() : new Choice[]{INHERIT, CONFIRM, BLOCKED};
        }

        @NotNull
        static Choice of(@Nullable String value) {
            for (Choice choice : values()) {
                if (choice.permission != null && choice.permission.name().equalsIgnoreCase(CommonUtils.notEmpty(value).trim())) {
                    return choice;
                }
            }
            return INHERIT;
        }

        @Override
        public String toString() {
            return permission == null ? AiMessages.ai_policy_inherit : describePermission(permission);
        }
    }

    @NotNull
    static String describePermission(@NotNull AIToolPermission permission) {
        return switch (permission) {
            case AUTO -> AiMessages.ai_policy_auto;
            case CONFIRM -> AiMessages.ai_policy_confirm;
            case BLOCKED -> AiMessages.ai_policy_blocked;
        };
    }

    private static final class PolicyTab extends JPanel implements OptionsSaving.Part {
        // The edited copy of the rules, and the saved rules to count and revert the changes
        private AIToolPolicy.Settings settings = AIToolPolicy.getInstance().getSettings();
        private AIToolPolicy.Settings saved = AIToolPolicy.getInstance().getSettings();
        private final List<AIFunctionDescriptor> tools = new ArrayList<>(AIToolCatalog.getTools(AIFunctionPurpose.ALL));
        private final JComboBox<Object> scopeCombo = new JComboBox<>();
        private final Map<AIToolAccess, JComboBox<Choice>> classCombos = new java.util.EnumMap<>(AIToolAccess.class);
        private final JTextField filterField = new JTextField(16);
        private final JLabel scopeNote = new JLabel(" "); //$NON-NLS-1$
        private final ToolTableModel tableModel = new ToolTableModel();
        private final JTable table = new JTable(tableModel);
        private final TableRowSorter<ToolTableModel> sorter = new TableRowSorter<>(tableModel);
        private boolean updating;

        PolicyTab() {
            super(new BorderLayout(0, 8));
            setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            tools.sort(Comparator.comparing((AIFunctionDescriptor t) -> CommonUtils.notEmpty(t.getCategoryId()))
                .thenComparing(AIFunctionDescriptor::getId));

            JPanel top = new JPanel();
            top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
            for (String rule : List.of(AiMessages.ai_policy_rule_production, AiMessages.ai_policy_rule_read_only,
                AiMessages.ai_policy_rule_dangerous)) {
                // Wraps at spaces only (an HTML label broke Korean words when the Options window is narrow)
                JComponent note = WrappingNote.withIcon(UiIcons.get("info"), rule, 0); //$NON-NLS-1$
                note.setAlignmentX(LEFT_ALIGNMENT);
                note.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
                top.add(note);
            }
            top.add(Box.createVerticalStrut(4));

            scopeCombo.addItem(AiMessages.ai_policy_all_connections);
            for (DBPDataSourceContainer container : QueryLibraryEditor.getConnections()) {
                scopeCombo.addItem(container);
            }
            scopeCombo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                    if (value instanceof DBPDataSourceContainer container) {
                        setText(AIToolPolicy.isProduction(container)
                            ? NLS.bind(AiMessages.ai_policy_connection_production, container.getName()) : container.getName());
                        setIcon(NodeIcons.getIcon(container.getDriver().getIcon()));
                    } else {
                        setIcon(null);
                    }
                    return this;
                }
            });
            scopeCombo.addActionListener(e -> scopeChanged());
            // The four rules do not fit one line in English or in a narrow Options window
            WrapFlowLayout scopeLayout = new WrapFlowLayout(UIScale.scale(10));
            scopeLayout.setVgap(UIScale.scale(4));
            JPanel scopeRow = new JPanel(scopeLayout);
            scopeRow.add(createLabeledCombo(AiMessages.ai_policy_scope, scopeCombo));
            for (AIToolAccess access : AIToolAccess.values()) {
                JComboBox<Choice> combo = new JComboBox<>(Choice.values());
                combo.addActionListener(e -> {
                    String key = AIToolPolicy.CLASS_KEY_PREFIX + access.name();
                    if (!updating && combo.getSelectedItem() instanceof Choice choice && choice != getShownRule(key, access)) {
                        setRule(key, choice);
                        tableModel.fireTableDataChanged();
                    }
                });
                classCombos.put(access, combo);
                scopeRow.add(createLabeledCombo(NLS.bind(AiMessages.ai_policy_class_rule, describeAccess(access)), combo));
            }
            scopeRow.setAlignmentX(LEFT_ALIGNMENT);
            top.add(scopeRow);
            scopeNote.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.warningForeground"); //$NON-NLS-1$
            scopeNote.setAlignmentX(LEFT_ALIGNMENT);
            top.add(scopeNote);
            filterField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, AiMessages.ai_policy_filter);
            filterField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
            filterField.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    applyFilter();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    applyFilter();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                }
            });
            JPanel filterRow = new JPanel(new BorderLayout());
            filterRow.add(filterField, BorderLayout.WEST);
            filterRow.setAlignmentX(LEFT_ALIGNMENT);
            top.add(Box.createVerticalStrut(4));
            top.add(filterRow);
            add(top, BorderLayout.NORTH);

            table.setRowSorter(sorter);
            table.setDefaultEditor(Choice.class, new DefaultCellEditor(new JComboBox<>()) {
                @Override
                @SuppressWarnings("unchecked")
                public Component getTableCellEditorComponent(JTable t, Object value, boolean isSelected, int row, int column) {
                    ((JComboBox<Choice>) editorComponent).setModel(
                        new DefaultComboBoxModel<>(Choice.values(getLimit(tools.get(t.convertRowIndexToModel(row))))));
                    return super.getTableCellEditorComponent(t, value, isSelected, row, column);
                }
            });
            table.setDefaultRenderer(Choice.class, new DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                    super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                    AIToolPermission limit = getLimit(tools.get(t.convertRowIndexToModel(row)));
                    setEnabled(limit != AIToolPermission.BLOCKED);
                    setToolTipText(limit == null ? null : ModelMessages.company_policy_locked);
                    return this;
                }
            });
            table.getColumnModel().getColumn(0).setPreferredWidth(190);
            table.getColumnModel().getColumn(1).setPreferredWidth(82);
            table.getColumnModel().getColumn(2).setPreferredWidth(95);
            table.getColumnModel().getColumn(3).setPreferredWidth(120);
            table.getColumnModel().getColumn(4).setPreferredWidth(243);
            table.setDefaultRenderer(String.class, new DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                    super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                    // The longest tool names and permissions (write and dangerous calls that differ) do not fit their columns
                    setToolTipText(getPreferredSize().width > t.getColumnModel().getColumn(column).getWidth() ? getText() : null);
                    return this;
                }
            });
            table.getColumnModel().getColumn(2).setCellRenderer(new DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                    super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                    if (value instanceof AIToolAccess access) {
                        setText(describeAccess(access));
                        if (!isSelected) {
                            setForeground(UIManager.getColor(access == AIToolAccess.DANGEROUS ? "Chromite.status.error" //$NON-NLS-1$
                                : access == AIToolAccess.WRITE ? "Chromite.status.warningForeground" : "Label.foreground")); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                    }
                    return this;
                }
            });
            JScrollPane scrollPane = new JScrollPane(table);
            scrollPane.setPreferredSize(new Dimension(UIScale.scale(640), UIScale.scale(300)));
            add(scrollPane, BorderLayout.CENTER);
            scopeChanged();
        }

        // One component of the wrapping row, so that a label stays with its combo
        @NotNull
        private static JPanel createLabeledCombo(@NotNull String label, @NotNull JComboBox<?> combo) {
            JPanel panel = new JPanel(new BorderLayout(UIScale.scale(6), 0));
            panel.add(new JLabel(label), BorderLayout.WEST);
            panel.add(combo, BorderLayout.CENTER);
            return panel;
        }

        @Nullable
        private DBPDataSourceContainer getScope() {
            return scopeCombo.getSelectedItem() instanceof DBPDataSourceContainer container ? container : null;
        }

        @NotNull
        private Map<String, String> getRules() {
            DBPDataSourceContainer scope = getScope();
            return scope == null ? settings.getDefaults() : settings.getConnections().computeIfAbsent(scope.getId(), id -> new java.util.LinkedHashMap<>());
        }

        @Nullable
        private AIToolPermission getLimit(@NotNull AIFunctionDescriptor tool) {
            return AIToolPolicy.getCompanyLimit(getScope(), tool.getId(), tool.getAccess());
        }

        /**
         * The rule of a class as its combo shows it.
         */
        @NotNull
        private Choice getShownRule(@NotNull String classKey, @NotNull AIToolAccess access) {
            return Choice.of(getRules().get(classKey), AIToolPolicy.getCompanyLimit(getScope(), classKey, access));
        }

        private void setRule(@NotNull String key, @NotNull Choice choice) {
            Map<String, String> rules = getRules();
            if (choice.permission == null) {
                rules.remove(key);
            } else {
                rules.put(key, choice.permission.name());
            }
        }

        private void scopeChanged() {
            updating = true;
            try {
                for (Map.Entry<AIToolAccess, JComboBox<Choice>> e : classCombos.entrySet()) {
                    String key = AIToolPolicy.CLASS_KEY_PREFIX + e.getKey().name();
                    AIToolPermission limit = AIToolPolicy.getCompanyLimit(getScope(), key, e.getKey());
                    JComboBox<Choice> combo = e.getValue();
                    combo.setModel(new DefaultComboBoxModel<>(Choice.values(limit)));
                    combo.setSelectedItem(getShownRule(key, e.getKey()));
                    combo.setEnabled(limit != AIToolPermission.BLOCKED);
                    combo.setToolTipText(limit == null ? null : ModelMessages.company_policy_locked);
                }
            } finally {
                updating = false;
            }
            DBPDataSourceContainer scope = getScope();
            if (scope != null && scope.isConnectionReadOnly()) {
                scopeNote.setText(AiMessages.ai_policy_scope_read_only);
            } else if (scope != null && AIToolPolicy.isProduction(scope)) {
                scopeNote.setText(AiMessages.ai_policy_scope_production);
            } else {
                scopeNote.setText(" "); //$NON-NLS-1$
            }
            tableModel.fireTableDataChanged();
        }

        private void applyFilter() {
            String text = filterField.getText().trim().toLowerCase(Locale.ROOT);
            sorter.setRowFilter(text.isEmpty() ? null : new RowFilter<>() {
                @Override
                public boolean include(Entry<? extends ToolTableModel, ? extends Integer> entry) {
                    AIFunctionDescriptor tool = tools.get(entry.getIdentifier());
                    return tool.getId().toLowerCase(Locale.ROOT).contains(text)
                        || tool.getName().toLowerCase(Locale.ROOT).contains(text)
                        || describeCategory(tool.getCategoryId()).toLowerCase(Locale.ROOT).contains(text);
                }
            });
        }

        @NotNull
        @Override
        public String getName() {
            return AiMessages.ai_options_policy;
        }

        /**
         * The rules (defaults and per connection) that differ from the saved ones.
         */
        @Override
        public int getChangeCount() {
            int count = countDifferences(settings.getDefaults(), saved.getDefaults());
            Set<String> connections = new HashSet<>(settings.getConnections().keySet());
            connections.addAll(saved.getConnections().keySet());
            for (String id : connections) {
                count += countDifferences(settings.getConnections().getOrDefault(id, Map.of()), saved.getConnections().getOrDefault(id, Map.of()));
            }
            return count;
        }

        private static int countDifferences(@NotNull Map<String, String> rules, @NotNull Map<String, String> savedRules) {
            Set<String> keys = new HashSet<>(rules.keySet());
            keys.addAll(savedRules.keySet());
            int count = 0;
            for (String key : keys) {
                if (!Objects.equals(rules.get(key), savedRules.get(key))) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public void save() throws Exception {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            AIToolPolicy.getInstance().setSettings(settings);
            saved = AIToolPolicy.getInstance().getSettings();
        }

        @Override
        public void revert() {
            if (table.isEditing()) {
                table.getCellEditor().cancelCellEditing();
            }
            settings = AIToolPolicy.getInstance().getSettings();
            saved = AIToolPolicy.getInstance().getSettings();
            scopeChanged();
        }

        private final class ToolTableModel extends AbstractTableModel {
            @Override
            public int getRowCount() {
                return tools.size();
            }

            @Override
            public int getColumnCount() {
                return 5;
            }

            @Override
            public String getColumnName(int column) {
                return switch (column) {
                    case 0 -> AiMessages.ai_policy_column_tool;
                    case 1 -> AiMessages.ai_policy_column_group;
                    case 2 -> AiMessages.ai_policy_column_class;
                    case 3 -> AiMessages.ai_policy_column_rule;
                    default -> AiMessages.ai_policy_column_effective;
                };
            }

            @Override
            public Class<?> getColumnClass(int column) {
                return switch (column) {
                    case 2 -> AIToolAccess.class;
                    case 3 -> Choice.class;
                    default -> String.class;
                };
            }

            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 3 && getLimit(tools.get(row)) != AIToolPermission.BLOCKED;
            }

            @Override
            public Object getValueAt(int row, int column) {
                AIFunctionDescriptor tool = tools.get(row);
                return switch (column) {
                    case 0 -> tool.getName() + " (" + tool.getId() + ")"; //$NON-NLS-1$ //$NON-NLS-2$
                    case 1 -> describeCategory(tool.getCategoryId());
                    case 2 -> tool.getAccess();
                    case 3 -> Choice.of(getRules().get(tool.getId()), getLimit(tool));
                    default -> describeEffective(tool);
                };
            }

            @Override
            public void setValueAt(Object value, int row, int column) {
                // An editor that is closed without a choice gives the shown value back: the user's own rule stays
                if (column == 3 && value instanceof Choice choice && choice != getValueAt(row, column)) {
                    setRule(tools.get(row).getId(), choice);
                    fireTableRowsUpdated(row, row);
                }
            }
        }

        /**
         * What the executor does with the calls of a tool: those of its own class, and the higher ones its classifier can raise a call
         * to (runSql DROP, getActualPlan UPDATE) where they get something else.
         */
        @NotNull
        private String describeEffective(@NotNull AIFunctionDescriptor tool) {
            AIToolAccess highest = AIToolAccessClassifier.highestAccess(tool);
            String own = describeCalls(tool, tool.getAccess());
            String write = tool.getAccess() == AIToolAccess.READ && highest.isWrite() ? describeCalls(tool, AIToolAccess.WRITE) : own;
            String dangerous = highest == AIToolAccess.DANGEROUS ? describeCalls(tool, AIToolAccess.DANGEROUS) : own;
            if (!write.equals(own) && write.equals(dangerous)) {
                return NLS.bind(AiMessages.ai_policy_effective_write_dangerous_calls, own, write);
            }
            String text = write.equals(own) ? own : NLS.bind(AiMessages.ai_policy_effective_write_calls, own, write);
            return dangerous.equals(own) ? text : NLS.bind(AiMessages.ai_policy_effective_dangerous_calls, text, dangerous);
        }

        @NotNull
        private String describeCalls(@NotNull AIFunctionDescriptor tool, @NotNull AIToolAccess access) {
            DBPDataSourceContainer scope = getScope();
            AIToolWrites writes = AgentTool.getWrites(tool, scope);
            if (scope != null && access.isWrite() && writes == AIToolWrites.DATABASE && scope.isConnectionReadOnly()) {
                return AiMessages.ai_policy_effective_read_only;
            }
            AIToolDecision decision = AIToolPolicy.resolve(settings, scope, tool, access, writes);
            if (tool.isAlwaysConfirmed() && decision.permission() != AIToolPermission.BLOCKED) {
                // The transaction guard asks whatever the rule allows (rollbackTransaction is READ, AUTO by default)
                return AiMessages.ai_policy_always_confirm;
            }
            return describePermission(decision.permission());
        }
    }

    @NotNull
    static String describeAccess(@NotNull AIToolAccess access) {
        return switch (access) {
            case READ -> AiMessages.ai_access_read;
            case WRITE -> AiMessages.ai_access_write;
            case DANGEROUS -> AiMessages.ai_access_dangerous;
        };
    }

    @NotNull
    static String describeCategory(@Nullable String categoryId) {
        return switch (CommonUtils.notEmpty(categoryId)) {
            case "agent.connections" -> AiMessages.ai_group_connections; //$NON-NLS-1$
            case "agent.metadata" -> AiMessages.ai_group_metadata; //$NON-NLS-1$
            case "agent.query" -> AiMessages.ai_group_query; //$NON-NLS-1$
            case "agent.data" -> AiMessages.ai_group_data; //$NON-NLS-1$
            case "agent.ddl" -> AiMessages.ai_group_ddl; //$NON-NLS-1$
            case "agent.transfer" -> AiMessages.ai_group_transfer; //$NON-NLS-1$
            case "agent.health" -> AiMessages.ai_group_health; //$NON-NLS-1$
            case "agent.performance" -> AiMessages.ai_group_performance; //$NON-NLS-1$
            case "agent.library" -> AiMessages.ai_group_library; //$NON-NLS-1$
            case "agent.editor" -> AiMessages.ai_group_editor; //$NON-NLS-1$
            default -> CommonUtils.notEmpty(categoryId);
        };
    }

    //////////////////////////////////////////////////////////
    // @ai command

    /**
     * The statement kind of an {@code @ai} rule's preference key.
     */
    @NotNull
    static String describeStatementKind(@NotNull String key) {
        return CommandRulesTab.describeKind(key).replace(":", ""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * What an {@code @ai} rule does, as its combo box says it.
     */
    @NotNull
    static String describeStatementRule(@NotNull AIQueryConfirmationRule rule) {
        return CommandRulesTab.describeRule(rule);
    }

    /**
     * What the model asks before it runs the SQL an {@code @ai} command of a script generated: one rule per statement kind.
     */
    private static final class CommandRulesTab extends JPanel implements OptionsSaving.Part {
        // The model's keys in the order of the rows
        private static final List<String> KEYS = List.of(AIConstants.AI_CONFIRM_SQL, AIConstants.AI_CONFIRM_DML, AIConstants.AI_CONFIRM_DDL,
            AIConstants.AI_CONFIRM_OTHER);
        private final Map<String, JComboBox<AIQueryConfirmationRule>> combos = new java.util.LinkedHashMap<>();

        CommandRulesTab() {
            super(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            JPanel form = new JPanel(new GridBagLayout());
            int row = 0;
            for (String key : KEYS) {
                // SWT's choices: "switch to manual commit" for data changes only, the only rule AIUtils.disableAutoCommitIfNeeded reads
                JComboBox<AIQueryConfirmationRule> combo = new JComboBox<>(key.equals(AIConstants.AI_CONFIRM_DML)
                    ? AIQueryConfirmationRule.values()
                    : new AIQueryConfirmationRule[]{AIQueryConfirmationRule.EXECUTE, AIQueryConfirmationRule.CONFIRM});
                combo.setRenderer(new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                        super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                        if (value instanceof AIQueryConfirmationRule rule) {
                            setText(describeRule(rule));
                        }
                        return this;
                    }
                });
                combo.setToolTipText(describeStatements(key));
                combos.put(key, combo);
                GridBagConstraints c = new GridBagConstraints();
                c.gridy = row++;
                c.anchor = GridBagConstraints.WEST;
                c.insets = new Insets(4, 0, 4, 10);
                form.add(new JLabel(describeKind(key)), c);
                c.gridx = 1;
                c.weightx = 1;
                form.add(combo, c);
            }
            // One width for the four combos (the data change combo has the longest choice), so that they line up
            int width = 0;
            for (JComboBox<AIQueryConfirmationRule> combo : combos.values()) {
                width = Math.max(width, combo.getPreferredSize().width);
            }
            for (JComboBox<AIQueryConfirmationRule> combo : combos.values()) {
                combo.setPreferredSize(new Dimension(width, combo.getPreferredSize().height));
            }
            add(form, BorderLayout.NORTH);
            revert();
        }

        /**
         * The rule the model applies for a key: no value or an unknown one asks (AIUtils.isConfirmationNeeded), and "switch to manual
         * commit" is read for data changes only, so on another key it runs without asking.
         */
        @NotNull
        private static AIQueryConfirmationRule getSavedRule(@NotNull String key) {
            DBPPreferenceStore store = DBWorkbench.getPlatform().getPreferenceStore();
            AIQueryConfirmationRule rule = CommonUtils.valueOf(AIQueryConfirmationRule.class, store.getString(key), AIQueryConfirmationRule.CONFIRM);
            return rule == AIQueryConfirmationRule.DISABLE_AUTOCOMMIT && !key.equals(AIConstants.AI_CONFIRM_DML)
                ? AIQueryConfirmationRule.EXECUTE : rule;
        }

        @NotNull
        private static String describeRule(@NotNull AIQueryConfirmationRule rule) {
            return switch (rule) {
                case EXECUTE -> AiMessages.ai_policy_auto;
                case CONFIRM -> AiMessages.ai_policy_confirm;
                case DISABLE_AUTOCOMMIT -> AiMessages.ai_command_rule_manual_commit;
            };
        }

        @NotNull
        private static String describeKind(@NotNull String key) {
            return switch (key) {
                case AIConstants.AI_CONFIRM_SQL -> AiMessages.ai_command_select;
                case AIConstants.AI_CONFIRM_DML -> AiMessages.ai_command_dml;
                case AIConstants.AI_CONFIRM_DDL -> AiMessages.ai_command_ddl;
                default -> AiMessages.ai_command_other;
            };
        }

        @NotNull
        private static String describeStatements(@NotNull String key) {
            return switch (key) {
                case AIConstants.AI_CONFIRM_SQL -> AiMessages.ai_command_select_tip;
                case AIConstants.AI_CONFIRM_DML -> AiMessages.ai_command_dml_tip;
                case AIConstants.AI_CONFIRM_DDL -> AiMessages.ai_command_ddl_tip;
                default -> AiMessages.ai_command_other_tip;
            };
        }

        @NotNull
        @Override
        public String getName() {
            return AiMessages.ai_options_command;
        }

        @Override
        public int getChangeCount() {
            int count = 0;
            for (Map.Entry<String, JComboBox<AIQueryConfirmationRule>> e : combos.entrySet()) {
                count += e.getValue().getSelectedItem() == getSavedRule(e.getKey()) ? 0 : 1;
            }
            return count;
        }

        /**
         * Writes the changed rules only: an untouched rule keeps having no value, as the model reads it today.
         */
        @Override
        public void save() throws Exception {
            DBPPreferenceStore store = DBWorkbench.getPlatform().getPreferenceStore();
            boolean changed = false;
            for (Map.Entry<String, JComboBox<AIQueryConfirmationRule>> e : combos.entrySet()) {
                if (e.getValue().getSelectedItem() instanceof AIQueryConfirmationRule rule && rule != getSavedRule(e.getKey())) {
                    store.setValue(e.getKey(), rule.name());
                    changed = true;
                }
            }
            if (changed) {
                PrefUtils.savePreferenceStore(store);
            }
        }

        @Override
        public void revert() {
            for (Map.Entry<String, JComboBox<AIQueryConfirmationRule>> e : combos.entrySet()) {
                e.getValue().setSelectedItem(getSavedRule(e.getKey()));
            }
        }
    }

    //////////////////////////////////////////////////////////
    // MCP server

    private static final class McpTab extends JPanel implements OptionsSaving.Part {
        private final JCheckBox enabledBox = new JCheckBox(AiMessages.ai_mcp_enable);
        private final JSpinner portSpinner = new JSpinner(new SpinnerNumberModel(AIMcpSettings.getPort(), 1024, 65535, 1));
        private final JLabel statusLabel = new JLabel();
        private final JLabel urlLabel = new JLabel();
        private final JPasswordField tokenField = new JPasswordField(36);
        private final JToggleButton showTokenButton = new JToggleButton(AiMessages.ai_mcp_show);
        private final JTextArea commandArea = new JTextArea(3, 60);
        private final char echoChar;

        McpTab() {
            super(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            enabledBox.setSelected(AIMcpSettings.isEnabled());
            CompanyPolicyUi.setLocked(enabledBox, DBPCompanyPolicy.isMcpServerOff());
            // A toggle: saved when it is clicked, the server starts or stops at once (Options save standard)
            enabledBox.addActionListener(e -> {
                AIMcpSettings.setEnabled(enabledBox.isSelected());
                refresh();
            });
            JPanel form = new JPanel(new GridBagLayout());
            int row = 0;
            row = addRow(form, row, null, enabledBox);
            JTextArea note = new WrappingNote(AiMessages.ai_mcp_note);
            note.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            row = addRow(form, row, null, note);
            JPanel portRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            portRow.add(portSpinner);
            portSpinner.setEditor(new JSpinner.NumberEditor(portSpinner, "#")); //$NON-NLS-1$
            row = addRow(form, row, AiMessages.ai_mcp_port, portRow);
            row = addRow(form, row, AiMessages.ai_mcp_status, statusLabel);
            row = addRow(form, row, AiMessages.ai_mcp_url, urlLabel);

            tokenField.setEditable(false);
            echoChar = tokenField.getEchoChar();
            showTokenButton.addActionListener(e -> tokenField.setEchoChar(showTokenButton.isSelected() ? (char) 0 : echoChar));
            JButton copyTokenButton = new JButton(AiMessages.ai_mcp_copy);
            copyTokenButton.addActionListener(e ->
                DBWorkbench.getPlatformUI().copyTextToClipboard(new String(tokenField.getPassword()), false));
            JButton regenerateButton = new JButton(AiMessages.ai_mcp_regenerate);
            regenerateButton.addActionListener(e -> regenerate());
            JPanel tokenRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            tokenRow.add(tokenField);
            for (JComponent button : List.of(showTokenButton, copyTokenButton, regenerateButton)) {
                tokenRow.add(Box.createHorizontalStrut(6));
                tokenRow.add(button);
            }
            row = addRow(form, row, AiMessages.ai_mcp_token, tokenRow);

            commandArea.setEditable(false);
            commandArea.setLineWrap(true);
            commandArea.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
            JButton copyCommandButton = new JButton(AiMessages.ai_mcp_copy_command);
            copyCommandButton.addActionListener(e -> DBWorkbench.getPlatformUI().copyTextToClipboard(commandArea.getText(), false));
            JPanel commandPanel = new JPanel(new BorderLayout(0, 4));
            JLabel commandNote = new JLabel(AiMessages.ai_mcp_command_note);
            commandNote.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            commandPanel.add(commandNote, BorderLayout.NORTH);
            commandPanel.add(new JScrollPane(commandArea), BorderLayout.CENTER);
            JPanel commandButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            commandButtons.add(copyCommandButton);
            commandPanel.add(commandButtons, BorderLayout.SOUTH);
            addRow(form, row, AiMessages.ai_mcp_command, commandPanel);
            add(form, BorderLayout.NORTH);
            portSpinner.addChangeListener(e -> updateCommand());
            refresh();
        }

        private static int addRow(@NotNull JPanel form, int row, @Nullable String label, @NotNull JComponent field) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row;
            c.anchor = GridBagConstraints.NORTHWEST;
            c.insets = new Insets(4, 0, 4, 10);
            if (label != null) {
                c.gridx = 0;
                form.add(new JLabel(label), c);
            }
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            form.add(field, c);
            return row + 1;
        }

        private void refresh() {
            AIMcpServer server = AIMcpServer.getInstance();
            if (server.isRunning()) {
                statusLabel.setText(NLS.bind(AiMessages.ai_mcp_running, server.getPort()));
                statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.success"); //$NON-NLS-1$
            } else if (server.getLastError() != null) {
                statusLabel.setText(NLS.bind(AiMessages.ai_mcp_failed, server.getLastError()));
                statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
            } else {
                statusLabel.setText(AiMessages.ai_mcp_stopped);
                statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            }
            try {
                tokenField.setText(AIMcpSettings.getToken());
            } catch (Exception e) {
                tokenField.setText(""); //$NON-NLS-1$
                log.warn("Can't read the MCP token", e);
            }
            updateCommand();
        }

        private void updateCommand() {
            String url = "http://127.0.0.1:" + portSpinner.getValue() + AIMcpServer.PATH; //$NON-NLS-1$
            urlLabel.setText(url);
            commandArea.setText(AIMcpSettings.getClaudeCodeCommand().replace(AIMcpSettings.getUrl(), url));
        }

        private void regenerate() {
            if (!SwingPlatformUI.confirmChange(this, AiMessages.ai_mcp_regenerate_question, AiMessages.ai_mcp_regenerate,
                AiMessages.ai_mcp_regenerate, JOptionPane.WARNING_MESSAGE)) {
                return;
            }
            try {
                tokenField.setText(AIMcpSettings.regenerateToken());
            } catch (Exception e) {
                ErrorDialog.show(this, AiMessages.ai_mcp_regenerate, null, e);
            }
        }

        @NotNull
        @Override
        public String getName() {
            return AiMessages.ai_mcp_port;
        }

        @Override
        public int getChangeCount() {
            return ((Number) portSpinner.getValue()).intValue() == AIMcpSettings.getPort() ? 0 : 1;
        }

        @Override
        public void save() {
            AIMcpSettings.setPort(((Number) portSpinner.getValue()).intValue());
            refresh();
        }

        @Override
        public void revert() {
            portSpinner.setValue(AIMcpSettings.getPort());
        }
    }

    //////////////////////////////////////////////////////////
    // Audit log

    private static final class AuditTab extends JPanel {
        private static final String ALL = "*"; //$NON-NLS-1$
        // Table.cellMargins 8 + 8, and the header's sort arrow
        private static final int LABEL_COLUMN_PADDING = 28;
        private final JTextField filterField = new JTextField(18);
        private final JComboBox<String> clientCombo = new JComboBox<>(new String[]{ALL, "CHAT", "MCP"}); //$NON-NLS-1$ //$NON-NLS-2$
        private final JComboBox<String> outcomeCombo = new JComboBox<>(new String[]{ALL, "SUCCESS", "ERROR", "DENIED", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "BLOCKED", "READ_ONLY", "CANCELED", "INVALID"}); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        private final JLabel countLabel = new JLabel(" "); //$NON-NLS-1$
        private final AuditTableModel model = new AuditTableModel();
        private final JTable table = new JTable(model);
        private final JTextArea detailArea = new JTextArea(6, 60);
        private List<JsonObject> all = List.of();

        AuditTab() {
            super(new BorderLayout(0, 6));
            setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            filterField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, AiMessages.ai_audit_filter);
            filterField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
            DefaultListCellRenderer allRenderer = new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                    if (ALL.equals(value)) {
                        setText(AiMessages.ai_audit_all);
                    } else if (value instanceof String s && list.getModel() == outcomeCombo.getModel()) {
                        setText(AiToolCard.describeOutcome(s));
                    } else if ("CHAT".equals(value)) { //$NON-NLS-1$
                        setText(AiMessages.ai_audit_client_chat);
                    } else if ("MCP".equals(value)) { //$NON-NLS-1$
                        setText(AiMessages.ai_audit_client_mcp);
                    }
                    return this;
                }
            };
            clientCombo.setRenderer(allRenderer);
            outcomeCombo.setRenderer(allRenderer);
            filterField.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    applyFilter();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    applyFilter();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                }
            });
            clientCombo.addActionListener(e -> applyFilter());
            outcomeCombo.addActionListener(e -> applyFilter());
            JButton refreshButton = new JButton(AiMessages.ai_audit_refresh, UiIcons.get("refresh")); //$NON-NLS-1$
            refreshButton.addActionListener(e -> load());
            JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            filters.add(filterField);
            filters.add(new JLabel(AiMessages.ai_audit_client));
            filters.add(clientCombo);
            filters.add(new JLabel(AiMessages.ai_audit_outcome));
            filters.add(outcomeCombo);
            filters.add(refreshButton);
            filters.add(countLabel);
            add(filters, BorderLayout.NORTH);

            table.setAutoCreateRowSorter(true);
            table.getSelectionModel().addListSelectionListener(e -> showDetail());
            // Free text: tool, connection, ms
            TableColumnModel columns = table.getColumnModel();
            columns.getColumn(2).setPreferredWidth(150);
            columns.getColumn(4).setPreferredWidth(140);
            columns.getColumn(7).setPreferredWidth(60);
            // Fixed format and fixed labels: time (0 is about the widest digit), client, class, policy, result
            fitLabels(0, List.of("0000-00-00 00:00:00")); //$NON-NLS-1$
            fitLabels(1, List.of(AiMessages.ai_audit_client_chat, AiMessages.ai_audit_client_mcp));
            fitLabels(3, Arrays.stream(AIToolAccess.values()).map(AiOptionsPage::describeAccess).toList());
            fitLabels(5, Arrays.stream(AIToolPermission.values()).map(AiOptionsPage::describePermission).toList());
            fitLabels(6, Arrays.stream(AIToolOutcome.values()).map(outcome -> AiToolCard.describeOutcome(outcome.name())).toList());
            JScrollPane tableScroll = new JScrollPane(table);
            tableScroll.setPreferredSize(new Dimension(UIScale.scale(640), UIScale.scale(240)));
            detailArea.setEditable(false);
            detailArea.setLineWrap(true);
            detailArea.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, new JScrollPane(detailArea));
            split.setResizeWeight(0.75);
            split.setBorder(BorderFactory.createEmptyBorder());
            add(split, BorderLayout.CENTER);
            JLabel fileLabel = new JLabel(NLS.bind(AiMessages.ai_audit_file, AIToolAuditLog.getInstance().getFile()));
            fileLabel.putClientProperty(FlatClientProperties.STYLE_CLASS, "small"); //$NON-NLS-1$
            fileLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            add(fileLabel, BorderLayout.SOUTH);
            load();
        }

        /**
         * Sizes a column whose values are fixed labels (or have a fixed format) to its longest label or its header,
         * with the cell margins and room for the sort arrow. Fixed numbers clipped "Chromite Agent" (client),
         * "Run automatically" (policy) and "Read-only connection" (result). The width is also the minimum, so fitting
         * the table to its width shrinks only the free text columns and never clips these.
         */
        private void fitLabels(int column, @NotNull List<String> labels) {
            FontMetrics metrics = table.getFontMetrics(table.getFont());
            int width = metrics.stringWidth(model.getColumnName(column));
            for (String label : labels) {
                width = Math.max(width, metrics.stringWidth(label));
            }
            width += UIScale.scale(LABEL_COLUMN_PADDING);
            table.getColumnModel().getColumn(column).setMinWidth(width);
            table.getColumnModel().getColumn(column).setPreferredWidth(width);
        }

        private void load() {
            countLabel.setText(AiMessages.ai_audit_loading);
            new AbstractJob("Read AI audit log") { //$NON-NLS-1$
                @NotNull
                @Override
                protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                    List<JsonObject> records = AIToolAuditLog.getInstance().readRecent(AUDIT_LIMIT);
                    SwingUtilities.invokeLater(() -> {
                        all = records;
                        applyFilter();
                    });
                    return Status.OK_STATUS;
                }
            }.schedule();
        }

        private void applyFilter() {
            String text = filterField.getText().trim().toLowerCase(Locale.ROOT);
            String client = (String) clientCombo.getSelectedItem();
            String outcome = (String) outcomeCombo.getSelectedItem();
            List<JsonObject> rows = new ArrayList<>();
            for (JsonObject record : all) {
                if (!ALL.equals(client) && !client.equals(get(record, "client"))) { //$NON-NLS-1$
                    continue;
                }
                if (!ALL.equals(outcome) && !outcome.equals(get(record, "outcome"))) { //$NON-NLS-1$
                    continue;
                }
                if (!text.isEmpty() && !record.toString().toLowerCase(Locale.ROOT).contains(text)) {
                    continue;
                }
                rows.add(record);
            }
            model.setRows(rows);
            countLabel.setText(NLS.bind(AiMessages.ai_audit_count, rows.size(), all.size()));
        }

        private void showDetail() {
            int viewRow = table.getSelectedRow();
            if (viewRow < 0) {
                detailArea.setText(""); //$NON-NLS-1$
                return;
            }
            JsonObject record = model.rows.get(table.convertRowIndexToModel(viewRow));
            detailArea.setText(new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(record));
            detailArea.setCaretPosition(0);
        }

        @NotNull
        private static String get(@NotNull JsonObject record, @NotNull String name) {
            JsonElement value = record.get(name);
            return value == null || value.isJsonNull() ? "" : value.isJsonPrimitive() ? value.getAsString() : value.toString(); //$NON-NLS-1$
        }

        @NotNull
        private static <E extends Enum<E>> String describeEnum(
            @NotNull Class<E> type,
            @NotNull String value,
            @NotNull java.util.function.Function<E, String> describe
        ) {
            E constant = CommonUtils.valueOf(type, value, null);
            return constant == null ? value : describe.apply(constant);
        }

        private static final class AuditTableModel extends AbstractTableModel {
            private static final String[] FIELDS = {"time", "client", "tool", "access", "connectionName", "permission", "outcome", "durationMs"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
            private List<JsonObject> rows = List.of();

            void setRows(@NotNull List<JsonObject> rows) {
                this.rows = rows;
                fireTableDataChanged();
            }

            @Override
            public int getRowCount() {
                return rows.size();
            }

            @Override
            public int getColumnCount() {
                return FIELDS.length;
            }

            @Override
            public String getColumnName(int column) {
                return switch (column) {
                    case 0 -> AiMessages.ai_audit_column_time;
                    case 1 -> AiMessages.ai_audit_column_client;
                    case 2 -> AiMessages.ai_audit_column_tool;
                    case 3 -> AiMessages.ai_audit_column_class;
                    case 4 -> AiMessages.ai_audit_column_connection;
                    case 5 -> AiMessages.ai_audit_column_policy;
                    case 6 -> AiMessages.ai_audit_column_outcome;
                    default -> AiMessages.ai_audit_column_ms;
                };
            }

            @Override
            public Object getValueAt(int row, int column) {
                String value = get(rows.get(row), FIELDS[column]);
                return switch (column) {
                    // ISO time without the offset and fraction: 2026-11-07 10:02:03
                    case 0 -> value.length() >= 19 ? value.substring(0, 19).replace('T', ' ') : value;
                    case 1 -> value.equals("CHAT") ? AiMessages.ai_audit_client_chat : value; //$NON-NLS-1$
                    // A merged tool's operation (changeSchema (dropTable)); records from before keep their tool id
                    case 2 -> get(rows.get(row), "operation").isEmpty() ? value : value + " (" + get(rows.get(row), "operation") + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    case 3 -> describeEnum(AIToolAccess.class, value, AiOptionsPage::describeAccess);
                    case 5 -> describeEnum(AIToolPermission.class, value, AiOptionsPage::describePermission);
                    case 6 -> value.isEmpty() ? value : AiToolCard.describeOutcome(value);
                    default -> value;
                };
            }
        }
    }
}
