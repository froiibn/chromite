/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.registry.maven;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.connection.DBPAuthInfo;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.secret.DBSSecretController;
import com.seizia.chromite.registry.RegistryConstants;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.encode.SimpleStringEncrypter;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.UnreadFiles;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLBuilder;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Maven repositories registry.
 *
 * 설계: 설치 폴더의 로컬 저장소(maven-local)는 설치 파일에 미리 넣은 드라이버를 담으므로 원격 저장소보다 먼저 찾는다.
 * 원격을 먼저 시도하면 폐쇄망에서 연결 시간 초과까지 기다린 뒤에야 로컬 파일을 쓰게 된다.
 * 원격 접근 자체를 막는 오프라인 모드는 {@link MavenRepository#checkNetworkAccessAllowed()}에서 처리한다.
 *
 * 변경 이력:
 * - 2026-11-06 로컬 저장소 조회 순서를 마지막에서 처음으로 변경(docs/chromite/drivers.md).
 * - 2026-11-08 저장할 때 추가한 저장소의 snapshot 속성을 scope 자식 요소보다 먼저 씀. 그룹(scope)이 있는 저장소를 저장하면
 *   "Attribute outside of element"로 실패했다(upstream 결함, docs/chromite/swing-options.md "남은 키 (2026-11-08 오후)").
 * - 2026-12-19 저장할 때 비운 사용자 이름·비밀번호와 뺀 저장소의 인증 정보를 보안 저장소에서 지움. 전에는 값이 있을 때만 써서 지운 값이
 *   다시 시작한 뒤 되살아났다(결함 456, docs/chromite/swing-options.md).
 * - 2026-12-29 읽지 못한 저장소 파일에 쓰지 않음({@link UnreadFiles}) (작업 1281, docs/chromite/settings-files.md).
 * - 2026-12-29 한 저장소의 로그인을 읽지 못해도 나머지 저장소를 읽고, 읽지 못한 로그인은 덮어쓰지 않음 (작업 1281, 같은 문서).
 */
public class MavenRegistry {
    private static final Log log = Log.getLog(MavenRegistry.class);

    public static final String MAVEN_LOCAL_REPO_ID = "local";
    public static final String MAVEN_LOCAL_REPO_NAME = "Local Repository";
    public static final String MAVEN_LOCAL_REPO_FOLDER = "maven-local";
    public static final String MAVEN_REPOSITORIES_CONFIG = "maven-repositories.xml";

    private static MavenRegistry instance = null;
    private final List<String> ignoredArtifactVersions = new ArrayList<>();

    public synchronized static MavenRegistry getInstance() {
        if (instance == null) {
            instance = new MavenRegistry();
            instance.init();
        }
        return instance;
    }

    private final List<MavenRepository> repositories = new ArrayList<>();
    private MavenRepository localRepository;
    // Cache for not found artifact ids. Avoid multiple remote metadata reading
    private final Map<String, MavenArtifactVersion> notFoundArtifacts = new HashMap<>();
    // Added repositories taken out since the last save: the save removes their user name and password from the secure storage
    private final Set<String> removedRepositoryIds = new HashSet<>();
    // Repositories whose stored user name and password could not be read: a save leaves the stored ones, unless the user entered new ones
    private final Set<String> unreadLoginIds = new HashSet<>();

    private MavenRegistry() {
    }

    boolean isVersionIgnored(String ref) {
        for (String ver : ignoredArtifactVersions) {
            if (ref.startsWith(ver)) {
                return true;
            }
        }
        return false;
    }

    private void init() {
        loadStandardRepositories();
        if (!DBWorkbench.isDistributed()) {
            // Custom Maven repos are not used in distributed apps
            loadCustomRepositories();
        }
        sortRepositories();
    }

    private void loadStandardRepositories() {
        // Load repositories info
        {
            IConfigurationElement[] extElements = Platform.getExtensionRegistry().getConfigurationElementsFor(MavenRepository.EXTENSION_ID);
            for (IConfigurationElement ext : extElements) {
                if ("repository".equals(ext.getName())) {
                    MavenRepository repository = new MavenRepository(ext);
                    repositories.add(repository);
                } else if ("ignoreArtifactVersion".equals(ext.getName())) {
                    ignoredArtifactVersions.add(ext.getAttribute("id"));
                }
            }
        }
        // Create local repository
        String localRepoURL;
        try {
            localRepoURL = Platform.getInstallLocation().getDataArea(MAVEN_LOCAL_REPO_FOLDER).toString();
        } catch (IOException e) {
            localRepoURL = Platform.getInstallLocation().getURL().toString() + "/" + MAVEN_LOCAL_REPO_FOLDER;
        }
        localRepository = new MavenRepository(
            MAVEN_LOCAL_REPO_ID,
            MAVEN_LOCAL_REPO_NAME,
            localRepoURL,
            MavenRepository.RepositoryType.LOCAL);
    }

    public void setCustomRepositories(List<MavenRepository> customRepositories) {
        // Clear not-found cache
        notFoundArtifacts.clear();
        // Remove old custom repos
        for (Iterator<MavenRepository> iter = this.repositories.iterator(); iter.hasNext(); ) {
            MavenRepository repository = iter.next();
            if (repository.getType() == MavenRepository.RepositoryType.CUSTOM) {
                removedRepositoryIds.add(repository.getId());
                iter.remove();
            }
        }
        // Add new and reorder
        this.repositories.addAll(customRepositories);
        for (MavenRepository repository : customRepositories) {
            removedRepositoryIds.remove(repository.getId());
        }
        sortRepositories();
    }

    public void loadCustomRepositories() {
        try {
            String config = DBWorkbench.getPlatform().getConfigurationController().loadConfigurationFile(MAVEN_REPOSITORIES_CONFIG);
            if (CommonUtils.isEmpty(config)) {
                return;
            }
            final Document reposDocument = XMLUtils.parseDocument(new StringReader(config));
            for (Element repoElement : XMLUtils.getChildElementList(reposDocument.getDocumentElement(), "repository")) {
                String repoID = repoElement.getAttribute("id");
                MavenRepository repo = findRepository(repoID);
                if (repo == null) {
                    String repoName = repoElement.getAttribute("name");
                    String repoURL = repoElement.getAttribute("url");
                    repo = new MavenRepository(
                        repoID,
                        repoName,
                        repoURL,
                        MavenRepository.RepositoryType.CUSTOM);
                    boolean snapshot = CommonUtils.toBoolean(repoElement.getAttribute("snapshot"));
                    repo.setIsSnapshot(snapshot);
                    List<String> scopes = new ArrayList<>();
                    for (Element scopeElement : XMLUtils.getChildElementList(repoElement, "scope")) {
                        scopes.add(scopeElement.getAttribute("group"));
                    }
                    repo.setScopes(scopes);

                    repositories.add(repo);
                }

                repo.setOrder(CommonUtils.toInt(repoElement.getAttribute("order")));
                repo.setEnabled(CommonUtils.toBoolean(repoElement.getAttribute("enabled")));

                String authUser = null;
                String authPassword = null;
                try {
                    DBSSecretController secrets = DBSSecretController.getGlobalSecretController();
                    authUser = secrets.getPrivateSecretValue("maven/" + repoID + "/auth-user");
                    authPassword = secrets.getPrivateSecretValue("maven/" + repoID + "/auth-password");
                } catch (DBException e) {
                    if (repoElement.hasAttribute("auth-user")) {
                        // A save would drop the login that an earlier version left in the file
                        throw e;
                    }
                    log.error("Can't read the user name and password of Maven repository '" + repoID + "'", e);
                    authUser = null;
                    unreadLoginIds.add(repoID);
                }

                // Backward compatibility
                if (CommonUtils.isEmpty(authUser)) {
                    authUser = repoElement.getAttribute("auth-user");
                    authPassword = repoElement.getAttribute("auth-password");
                    if (!CommonUtils.isEmpty(authPassword)) {
                        authPassword = SimpleStringEncrypter.INSTANCE.decrypt(authPassword);
                    }
                }

                if (CommonUtils.isNotEmpty(authUser)) {
                    repo.getAuthInfo().setUserName(authUser);
                    if (CommonUtils.isNotEmpty(authPassword)) {
                        repo.getAuthInfo().setUserPassword(authPassword);
                    }
                }
            }
        } catch (Exception e) {
            UnreadFiles.add(MAVEN_REPOSITORIES_CONFIG, ModelMessages.settings_unread_maven, e);
        }
    }

    @NotNull
    public List<MavenRepository> getRepositories() {
        return repositories;
    }

    @Nullable
    public MavenArtifactVersion findArtifact(@NotNull DBRProgressMonitor monitor, @Nullable MavenArtifactVersion owner, @NotNull MavenArtifactReference ref) {
        String fullId = ref.getId();
        MavenArtifactVersion notFoundVersion = notFoundArtifacts.get(fullId);
        if (notFoundVersion != null) {
            return notFoundVersion;
        }
        MavenArtifactVersion artifact = findInRepositories(monitor, owner, ref);
        if (artifact != null) {
            return artifact;
        }

        // Not found
        notFoundVersion = MavenArtifactVersion.createInvalidVersion(
            new MavenArtifact(
                MavenRepository.UnknownRepository,
                ref.getGroupId(),
                ref.getArtifactId(),
                ref.getClassifier(),
                ref.getFallbackVersion()),
            ref.getVersion());
        notFoundArtifacts.put(fullId, notFoundVersion);
        return notFoundVersion;
    }

    public void resetArtifactInfo(MavenArtifactReference artifactReference) {
        notFoundArtifacts.remove(artifactReference.getId());

        for (MavenRepository repository : repositories) {
            repository.resetArtifactCache(artifactReference);
        }
        localRepository.resetArtifactCache(artifactReference);
    }

    @Nullable
    private MavenArtifactVersion findInRepositories(@NotNull DBRProgressMonitor monitor, MavenArtifactVersion owner, @NotNull MavenArtifactReference ref) {
        MavenRepository currentRepository = owner == null ? null : owner.getArtifact().getRepository();
        // Bundled artifacts first: the local repository needs no network access
        if (localRepository != currentRepository) {
            MavenArtifactVersion artifact = localRepository.findArtifact(monitor, ref);
            if (artifact != null) {
                return artifact;
            }
        }
        if (currentRepository != null) {
            MavenArtifactVersion artifact = currentRepository.findArtifact(monitor, ref);
            if (artifact != null) {
                return artifact;
            }
        }

        // Try all available repositories (without resolve)
        for (MavenRepository repository : repositories) {
            if (!repository.isEnabled()) {
                continue;
            }
            if (repository != currentRepository) {
                if (!repository.getScopes().isEmpty()) {
                    // Check scope (group id)
                    if (!repository.getScopes().contains(ref.getGroupId())) {
                        continue;
                    }
                }
                MavenArtifactVersion artifact = repository.findArtifact(monitor, ref);
                if (artifact != null) {
                    return artifact;
                }
            }
        }
        if (owner != null) {
            // Try context repositories
            for (MavenRepository repository : owner.getActiveRepositories()) {
                if (repository != currentRepository) {
                    MavenArtifactVersion artifact = repository.findArtifact(monitor, ref);
                    if (artifact != null) {
                        return artifact;
                    }
                }
            }
        }

        log.warn("Maven artifact '" + ref + "' not found in any available repository.");

        return null;
    }

    public MavenRepository findRepository(String id) {
        for (MavenRepository repository : repositories) {
            if (repository.getId().equals(id)) {
                return repository;
            }
        }
        return null;
    }

    public void saveConfiguration() throws DBException, IOException {
        // Before the user names and passwords are saved
        UnreadFiles.checkCanSave(MAVEN_REPOSITORIES_CONFIG);
        sortRepositories();

        DBSSecretController secrets = DBSSecretController.getGlobalSecretController();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        XMLBuilder xml = new XMLBuilder(baos, GeneralUtils.UTF8_ENCODING);
        xml.setBeautify(true);
        try (var e1 = xml.startElement("maven")) {
            for (MavenRepository repository : repositories) {
                try (final XMLBuilder.Element e2 = xml.startElement("repository")) {
                    xml.addAttribute("id", repository.getId());
                    xml.addAttribute("order", repository.getOrder());
                    xml.addAttribute("enabled", repository.isEnabled());
                    if (repository.getType() != MavenRepository.RepositoryType.GLOBAL) {
                        xml.addAttribute("url", repository.getUrl());
                        xml.addAttribute("name", repository.getName());
                        if (!CommonUtils.isEmpty(repository.getDescription())) {
                            xml.addAttribute("description", repository.getDescription());
                        }
                        // Attributes before the child elements: XMLBuilder can't add one after them
                        xml.addAttribute(RegistryConstants.ATTR_SNAPSHOT, repository.isSnapshot());
                        for (String scope : repository.getScopes()) {
                            try (final XMLBuilder.Element e3 = xml.startElement("scope")) {
                                xml.addAttribute("group", scope);
                            }
                        }
                        // An empty value removes the stored one. The password goes only with a user name, as it is read
                        final DBPAuthInfo authInfo = repository.getAuthInfo();
                        String authUser = CommonUtils.nullIfEmpty(authInfo.getUserName());
                        if (authUser != null || !unreadLoginIds.contains(repository.getId())) {
                            secrets.setPrivateSecretValue("maven/" + repository.getId() + "/auth-user", authUser);
                            secrets.setPrivateSecretValue("maven/" + repository.getId() + "/auth-password",
                                authUser == null ? null : CommonUtils.nullIfEmpty(authInfo.getUserPassword()));
                            secrets.flushChanges();
                            unreadLoginIds.remove(repository.getId());
                        }
                    }
                }
            }
        }
        for (String repositoryId : removedRepositoryIds) {
            secrets.setPrivateSecretValue("maven/" + repositoryId + "/auth-user", null);
            secrets.setPrivateSecretValue("maven/" + repositoryId + "/auth-password", null);
            secrets.flushChanges();
        }
        removedRepositoryIds.clear();
        xml.flush();

        DBWorkbench.getPlatform().getConfigurationController().saveConfigurationFile(
            MAVEN_REPOSITORIES_CONFIG,
            baos.toString(StandardCharsets.UTF_8));
    }

    private void sortRepositories() {
        repositories.sort(Comparator.comparingInt(MavenRepository::getOrder));
    }

}
