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
package com.seizia.chromite.model.ai.engine.copilot;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.seizia.chromite.model.ai.engine.OAuthDeviceCodeFlow;
import com.seizia.chromite.model.ai.engine.openai.AIAccountAuthenticator;
import com.seizia.chromite.runtime.WebUtils;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.HttpConstants;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;

/**
 * GitHub sign-in with the device flow of Chromite's own OAuth app: the user enters a code on github.com, and the token GitHub
 * then issues goes to {@link CopilotProperties#setGitHubToken}.
 *
 * 설계:
 * <ul>
 *     <li>데스크톱 앱은 비밀을 지킬 수 없으므로 client secret이 필요 없는 장치 흐름만 쓴다.</li>
 *     <li>{@link #OAUTH_CLIENT_ID}는 Chromite가 등록한 앱의 것만 넣는다. 다른 제품의 ID를 쓰면 그 제품인 척하는 것이 된다. 비어 있는 동안
 *     {@link #isAvailable}이 false라서 화면에 로그인 단추가 없고, 토큰 칸만 있다.</li>
 *     <li>범위(scope)는 청하지 않는다. 저장소를 읽을 일이 없고, 공식 문서는 Copilot 요청에 필요한 범위를 따로 적지 않는다.</li>
 *     <li>OAuth 앱의 "만료되는 토큰"은 켜지 않는다고 본다. 켜면 새로 고침 토큰을 다뤄야 한다.</li>
 *     <li>코드를 기다리는 간격과 취소는 OpenAI 로그인과 같은 {@link OAuthDeviceCodeFlow}가 맡는다. 연결은 {@link WebUtils}로 열어 앱의 프록시를
 *     따른다. 토큰은 POST 본문의 답에만 있어 주소를 적는 로그에 남지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "로그인")
 */
public final class CopilotAccountAuthenticator implements AIAccountAuthenticator {

    /**
     * Client ID of the GitHub OAuth app of Chromite. Empty until the app is registered; the sign-in is then not offered.
     */
    private static final String OAUTH_CLIENT_ID = ""; //$NON-NLS-1$

    private static final String DEVICE_CODE_URL = "https://github.com/login/device/code"; //$NON-NLS-1$
    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token"; //$NON-NLS-1$
    private static final String DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"; //$NON-NLS-1$
    private static final int TIMEOUT_MS = 30_000;

    /**
     * Whether Chromite has an OAuth app to sign in with.
     */
    public static boolean isAvailable() {
        return !OAUTH_CLIENT_ID.isEmpty() && AIAccountAuthenticator.isSupported();
    }

    @NotNull
    @Override
    public DeviceAuthorization startDeviceAuthorization() throws DBException {
        JsonObject response = post(DEVICE_CODE_URL, Map.of("client_id", OAUTH_CLIENT_ID)); //$NON-NLS-1$
        if (response.has("error")) { //$NON-NLS-1$
            throw createError(response);
        }
        return new DeviceAuthorization(
            getString(response, "device_code"), //$NON-NLS-1$
            getString(response, "user_code"), //$NON-NLS-1$
            URI.create(getString(response, "verification_uri")), //$NON-NLS-1$
            response.has("interval") ? response.get("interval").getAsInt() : 5, //$NON-NLS-1$ //$NON-NLS-2$
            response.has("expires_in") ? response.get("expires_in").getAsLong() : 900); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    @Override
    public DeviceAuthorizationPollResult pollDeviceAuthorization(
        @NotNull DeviceAuthorization authorization,
        @NotNull CompletableFuture<Void> cancellation
    ) throws DBException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", OAUTH_CLIENT_ID); //$NON-NLS-1$
        form.put("device_code", authorization.deviceCode()); //$NON-NLS-1$
        form.put("grant_type", DEVICE_GRANT); //$NON-NLS-1$
        JsonObject response = post(TOKEN_URL, form);
        if (response.has("error")) { //$NON-NLS-1$
            return switch (response.get("error").getAsString()) { //$NON-NLS-1$
                case "authorization_pending" -> DeviceAuthorizationPollResult.pending(); //$NON-NLS-1$
                case "slow_down" -> DeviceAuthorizationPollResult.slowDown(); //$NON-NLS-1$
                default -> throw createError(response);
            };
        }
        return DeviceAuthorizationPollResult.complete(new Tokens(
            getString(response, "access_token"), "", 0, null, null)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    @Override
    public Tokens completeDeviceAuthorization(
        @NotNull DeviceAuthorization authorization,
        @NotNull CompletableFuture<Void> cancellation
    ) throws DBException {
        return new OAuthDeviceCodeFlow().complete(this, authorization, cancellation, "GitHub"); //$NON-NLS-1$
    }

    @NotNull
    @Override
    public Tokens refresh(@NotNull String refreshToken) throws DBException {
        throw new DBException("GitHub sign-in tokens are not refreshed");
    }

    @NotNull
    private static JsonObject post(@NotNull String url, @NotNull Map<String, String> form) throws DBException {
        StringJoiner body = new StringJoiner("&"); //$NON-NLS-1$
        form.forEach((name, value) -> body.add(name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8))); //$NON-NLS-1$
        try {
            URLConnection connection = WebUtils.openURLConnection(url, null, null, "POST", 1, TIMEOUT_MS, Map.of( //$NON-NLS-1$
                HttpConstants.HEADER_ACCEPT, HttpConstants.CONTENT_TYPE_JSON,
                HttpConstants.HEADER_CONTENT_TYPE, HttpConstants.CONTENT_TYPE_APP_FORM));
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.US_ASCII));
            }
            try (InputStream in = connection.getInputStream()) {
                return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } catch (IOException | RuntimeException e) {
            throw new DBException("GitHub sign-in request failed", e);
        }
    }

    @NotNull
    private static DBException createError(@NotNull JsonObject response) {
        return new DBException("GitHub sign-in failed: " + (response.has("error_description") //$NON-NLS-2$
            ? response.get("error_description").getAsString() //$NON-NLS-1$
            : response.get("error").getAsString())); //$NON-NLS-1$
    }

    @NotNull
    private static String getString(@NotNull JsonObject response, @NotNull String name) throws DBException {
        if (!response.has(name)) {
            throw new DBException("GitHub sign-in answer has no " + name);
        }
        return response.get(name).getAsString();
    }
}
