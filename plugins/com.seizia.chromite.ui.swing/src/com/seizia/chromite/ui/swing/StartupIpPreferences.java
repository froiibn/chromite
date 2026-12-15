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

import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.rcp.DesktopApplicationImpl;
import org.jkiss.code.NotNull;
import org.jkiss.utils.CommonUtils;

import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * The preferred IP addresses of the settings ({@code connections.preferredIPAddresses}) as the JDK system property
 * {@code java.net.preferIPv6Addresses}, set at the very start of the application.
 *
 * 설계:
 * <ul>
 *     <li><b>왜 이렇게 이른가.</b> JDK는 {@code java.net.preferIPv6Addresses}를 {@code InetAddress}를 초기화할 때 한 번 읽는다. 그 초기화는
 *     시작의 맨 앞 단계인 Look and Feel 설치 중이다: 운영체제 테마를 읽는 JNA가 임시 파일을 만들고, 그 이름의 {@code SecureRandom} 시드가
 *     {@code NetworkInterface}를 부른다. Equinox와 런처는 그 전에 {@code InetAddress}를 초기화하지 않는다(클래스 초기화 기록으로 확인, -data 시작과
 *     기본 작업 공간 시작 모두). 설정 저장소는 작업 공간을 잠근 뒤에야 만들어지므로, 그보다 앞서 이 키만 직접 읽는다.</li>
 *     <li><b>IP 스택은 다루지 않는다.</b> {@code java.net.preferIPv4Stack}은 JDK가 네트워크 라이브러리(libnet)를 적재할 때 읽고, 그 적재는
 *     JDK가 자기 파일 시스템을 준비할 때(런처보다 앞) 일어난다. 애플리케이션 코드에서 정하면 조회만 IPv4가 되고 소켓은 IPv6로 남는 반쪽 상태가
 *     되어 화면에 두지 않는다(시작 인수 {@code -Djava.net.preferIPv4Stack=true}로만 정한다).</li>
 *     <li><b>읽기만.</b> 작업 공간 위치를 잠그지 않고 정하기만 해서(-data면 그 위치, 아니면 기본 작업 공간) 이 번들의 인스턴스 설정 파일을
 *     {@link Properties}로 읽는다(Eclipse가 쓰는 형식). Eclipse 설정 서비스를 일찍 띄우지 않고, 아무것도 만들거나 쓰지 않는다.
 *     파일이 없거나 읽을 수 없거나 값이 이상하면 자동(시스템 속성을 건드리지 않음)이다.</li>
 *     <li><b>작업 공간 이전.</b> 기본 작업 공간이 비어 있어 옛 위치에서 복사하는 시작({@link WorkspaceLocationMigration})과 이름 변경 전 작업
 *     공간의 시작은 이 파일이 아직 없어 자동이다. 옛 작업 공간의 값은 그때까지 적용된 적이 없었고, 복사된 값은 다음 시작부터 적용된다.</li>
 *     <li><b>확인.</b> 이미 초기화되었는지는 초기화하지 않고는 알 수 없다(JDK가 공개하지 않음). 그래서 값을 정한 뒤 루프백 주소의 종류를 본다
 *     ({@link #describe}). 자동이면 보지 않는다. IPv4는 JDK 기본값과 같아 결과로 구별되지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: IP 주소 선호를 JDK가 읽기 전에 적용 (앱 변경 377, docs/chromite/platform-startup.md "IP 주소 선호")
 */
final class StartupIpPreferences {

    private static final String PROP_PREFER_IPV6_ADDRESSES = "java.net.preferIPv6Addresses"; //$NON-NLS-1$

    // Instance preferences of this bundle, which is the model's main bundle (ModelPreferences.setMainBundle)
    private static final String PREFS_FILE = DesktopApplicationImpl.WORKSPACE_PLUGINS_FOLDER + "/" //$NON-NLS-1$
        + DesktopApplicationImpl.CORE_RUNTIME_PLUGIN_ID + "/.settings/" + ChromiteSwingActivator.PLUGIN_ID + ".prefs"; //$NON-NLS-1$ //$NON-NLS-2$

    private static ModelPreferences.IPType appliedAddresses = ModelPreferences.IPType.AUTO;
    private static String source = "not read"; //$NON-NLS-1$

    private StartupIpPreferences() {
    }

    /**
     * Reads the setting of a workspace and sets the JDK property when it is not Auto. Never throws.
     */
    static void apply(@NotNull Path workspaceFolder) {
        Path file = workspaceFolder.resolve(DBPWorkspace.METADATA_FOLDER).resolve(PREFS_FILE);
        try {
            if (!Files.isRegularFile(file)) {
                source = "no settings file " + file; //$NON-NLS-1$
                return;
            }
            Properties props = new Properties();
            try (InputStream is = Files.newInputStream(file)) {
                props.load(is);
            }
            appliedAddresses = CommonUtils.valueOf(ModelPreferences.IPType.class,
                props.getProperty(ModelPreferences.PROP_PREFERRED_IP_ADDRESSES), ModelPreferences.IPType.AUTO);
            source = file.toString();
        } catch (Exception e) {
            appliedAddresses = ModelPreferences.IPType.AUTO;
            source = "settings file " + file + " not read: " + e; //$NON-NLS-1$ //$NON-NLS-2$
            return;
        }
        if (appliedAddresses != ModelPreferences.IPType.AUTO) {
            System.setProperty(PROP_PREFER_IPV6_ADDRESSES, String.valueOf(appliedAddresses == ModelPreferences.IPType.IPV6));
        }
    }

    /**
     * A line for the debug log: what was applied at the start, from where, the value of the setting now (a different value,
     * e.g. after the workspace was copied, applies from the next start) and, when not Auto, whether the JDK uses it: the
     * loopback address is IPv6 only when IPv6 addresses are preferred (no I/O). A mismatch means the JDK initialised
     * {@code InetAddress} before {@link #apply}.
     */
    @NotNull
    static String describe() {
        StringBuilder line = new StringBuilder("Network: IP addresses ").append(appliedAddresses) //$NON-NLS-1$
            .append(" (").append(source).append(')'); //$NON-NLS-1$
        ModelPreferences.IPType setting = ModelPreferences.IPType.getPreferredAddresses();
        if (setting != appliedAddresses) {
            line.append("; the setting says ").append(setting).append(", from the next start"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (appliedAddresses != ModelPreferences.IPType.AUTO) {
            boolean ipv6Loopback = InetAddress.getLoopbackAddress() instanceof Inet6Address;
            line.append("; loopback ").append(ipv6Loopback ? "IPv6" : "IPv4") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                .append(ipv6Loopback == (appliedAddresses == ModelPreferences.IPType.IPV6)
                    ? (ipv6Loopback ? ", in effect" : ", as set (also the JDK default)") //$NON-NLS-1$ //$NON-NLS-2$
                    : ", NOT in effect (the JDK initialised its addresses before the start applied the setting)"); //$NON-NLS-1$
        }
        return line.toString();
    }
}
