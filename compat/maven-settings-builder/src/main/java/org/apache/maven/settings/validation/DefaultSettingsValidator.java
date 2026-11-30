/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.settings.validation;

import javax.inject.Named;
import javax.inject.Singleton;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.maven.settings.Mirror;
import org.apache.maven.settings.Profile;
import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Repository;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.TokenHeader;
import org.apache.maven.settings.building.SettingsProblem.Severity;
import org.apache.maven.settings.building.SettingsProblemCollector;

/**
 * @deprecated since 4.0.0, use {@code org.apache.maven.impl.DefaultSettingsValidator} instead
 */
@Named
@Singleton
@Deprecated(since = "4.0.0")
public class DefaultSettingsValidator implements SettingsValidator {

    private static final String ID = "[\\w.-]+";
    private static final Pattern ID_REGEX = Pattern.compile(ID);

    private static final String ILLEGAL_REPO_ID_CHARS = "\\/:\"<>|?*"; // ILLEGAL_FS_CHARS

    // RFC 9110 field name; the same rule and list as the resolver HTTP transports apply when sending the token
    private static final Pattern TOKEN_HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    private static final Set<String> FORBIDDEN_TOKEN_HEADERS = new HashSet<>(Arrays.asList(
            "access-control-request-headers",
            "access-control-request-method",
            "connection",
            "content-length",
            "content-transfer-encoding",
            "expect",
            "host",
            "keep-alive",
            "origin",
            "proxy-authorization",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade",
            "via"));

    @Override
    public void validate(Settings settings, SettingsProblemCollector problems) {
        if (settings.isUsePluginRegistry()) {
            addViolation(problems, Severity.WARNING, "usePluginRegistry", null, "is deprecated and has no effect.");
        }

        List<String> pluginGroups = settings.getPluginGroups();

        if (pluginGroups != null) {
            for (int i = 0; i < pluginGroups.size(); i++) {
                String pluginGroup = pluginGroups.get(i).trim();

                if (pluginGroup.isEmpty()) {
                    addViolation(
                            problems, Severity.ERROR, "pluginGroups.pluginGroup[" + i + "]", null, "must not be empty");
                } else if (!ID_REGEX.matcher(pluginGroup).matches()) {
                    addViolation(
                            problems,
                            Severity.ERROR,
                            "pluginGroups.pluginGroup[" + i + "]",
                            null,
                            "must denote a valid group id and match the pattern " + ID);
                }
            }
        }

        List<Server> servers = settings.getServers();

        if (servers != null) {
            Set<String> serverIds = new HashSet<>();

            for (int i = 0; i < servers.size(); i++) {
                Server server = servers.get(i);

                validateStringNotEmpty(problems, "servers.server[" + i + "].id", server.getId(), null);

                if (!serverIds.add(server.getId())) {
                    addViolation(
                            problems,
                            Severity.WARNING,
                            "servers.server.id",
                            null,
                            "must be unique but found duplicate server with id " + server.getId());
                }
            }

            for (int i = 0; i < servers.size(); i++) {
                Server server = servers.get(i);
                for (int a = 0; a < server.getAliases().size(); a++) {
                    String alias = server.getAliases().get(a);
                    validateStringNotEmpty(
                            problems, "servers.server[" + i + "].aliases[" + a + "]", alias, server.getId());
                    if (!serverIds.add(alias)) {
                        addViolation(
                                problems,
                                Severity.WARNING,
                                "servers.server[" + i + "].aliases[" + a + "]",
                                server.getId(),
                                "must be unique across all server ids and aliases but found duplicate alias " + alias);
                    }
                }

                validateRepositoryOrigins(problems, server, i);

                validateTokens(problems, server, i);
            }
        }

        List<Mirror> mirrors = settings.getMirrors();

        if (mirrors != null) {
            for (Mirror mirror : mirrors) {
                validateStringNotEmpty(problems, "mirrors.mirror.id", mirror.getId(), mirror.getUrl());

                validateBannedCharacters(
                        problems, "mirrors.mirror.id", Severity.WARNING, mirror.getId(), null, ILLEGAL_REPO_ID_CHARS);

                if ("local".equals(mirror.getId())) {
                    addViolation(
                            problems,
                            Severity.WARNING,
                            "mirrors.mirror.id",
                            null,
                            "must not be 'local'"
                                    + ", this identifier is reserved for the local repository"
                                    + ", using it for other repositories will corrupt your repository metadata.");
                }

                validateStringNotEmpty(problems, "mirrors.mirror.url", mirror.getUrl(), mirror.getId());

                validateStringNotEmpty(problems, "mirrors.mirror.mirrorOf", mirror.getMirrorOf(), mirror.getId());
            }
        }

        List<Profile> profiles = settings.getProfiles();

        if (profiles != null) {
            Set<String> profileIds = new HashSet<>();

            for (Profile profile : profiles) {
                if (!profileIds.add(profile.getId())) {
                    addViolation(
                            problems,
                            Severity.WARNING,
                            "profiles.profile.id",
                            null,
                            "must be unique but found duplicate profile with id " + profile.getId());
                }

                String prefix = "profiles.profile[" + profile.getId() + "].";

                validateRepositories(problems, profile.getRepositories(), prefix + "repositories.repository");
                validateRepositories(
                        problems, profile.getPluginRepositories(), prefix + "pluginRepositories.pluginRepository");
            }
        }

        List<Proxy> proxies = settings.getProxies();

        if (proxies != null) {
            Set<String> proxyIds = new HashSet<>();

            for (Proxy proxy : proxies) {
                if (!proxyIds.add(proxy.getId())) {
                    addViolation(
                            problems,
                            Severity.WARNING,
                            "proxies.proxy.id",
                            null,
                            "must be unique but found duplicate proxy with id " + proxy.getId());
                }
                validateStringNotEmpty(problems, "proxies.proxy.host", proxy.getHost(), proxy.getId());
            }
        }
    }

    private void validateRepositories(SettingsProblemCollector problems, List<Repository> repositories, String prefix) {
        Set<String> repoIds = new HashSet<>();

        for (Repository repository : repositories) {
            validateStringNotEmpty(problems, prefix + ".id", repository.getId(), repository.getUrl());

            validateBannedCharacters(
                    problems, prefix + ".id", Severity.WARNING, repository.getId(), null, ILLEGAL_REPO_ID_CHARS);

            if ("local".equals(repository.getId())) {
                addViolation(
                        problems,
                        Severity.WARNING,
                        prefix + ".id",
                        null,
                        "must not be 'local'"
                                + ", this identifier is reserved for the local repository"
                                + ", using it for other repositories will corrupt your repository metadata.");
            }

            if (!repoIds.add(repository.getId())) {
                addViolation(
                        problems,
                        Severity.WARNING,
                        prefix + ".id",
                        null,
                        "must be unique but found duplicate repository with id " + repository.getId());
            }

            validateStringNotEmpty(problems, prefix + ".url", repository.getUrl(), repository.getId());

            if ("legacy".equals(repository.getLayout())) {
                addViolation(
                        problems,
                        Severity.WARNING,
                        prefix + ".layout",
                        repository.getId(),
                        "uses the unsupported value 'legacy', artifact resolution might fail.");
            }
        }
    }

    private static void validateRepositoryOrigins(SettingsProblemCollector problems, Server server, int index) {
        for (int o = 0; o < server.getRepositoryOrigins().size(); o++) {
            String repositoryOrigin = server.getRepositoryOrigins().get(o);
            String fieldName = "servers.server[" + index + "].repositoryOrigins[" + o + "]";

            if (!validateStringNotEmpty(problems, fieldName, repositoryOrigin, server.getId())) {
                continue;
            }

            // settings are validated before they are interpolated here, so a placeholder is not something
            // this validator can judge
            if (repositoryOrigin.contains("${")) {
                continue;
            }

            String invalid = invalidRepositoryOriginReason(repositoryOrigin);
            if (invalid != null) {
                addViolation(problems, Severity.ERROR, fieldName, server.getId(), invalid);
                continue;
            }

            String ignored = ignoredRepositoryOriginPartsReason(repositoryOrigin);
            if (ignored != null) {
                addViolation(problems, Severity.WARNING, fieldName, server.getId(), ignored);
            }
        }
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    private static void validateTokens(SettingsProblemCollector problems, Server server, int index) {
        String prefix = "servers.server[" + index + "]";
        // lower case names, as the transports reject the same header twice in any letter case
        Set<String> names = new HashSet<>();
        String authorization = null;
        if (!isEmpty(server.getToken())) {
            validateTokenValue(problems, server, prefix + ".token", server.getToken());
            names.add("authorization");
            authorization = prefix + ".token";
        }
        for (int i = 0; i < server.getTokenHeaders().size(); i++) {
            TokenHeader tokenHeader = server.getTokenHeaders().get(i);
            String path = prefix + ".tokenHeaders.tokenHeader[" + i + "]";
            String name = tokenHeader.getName();
            if (isEmpty(name)) {
                addViolation(problems, Severity.ERROR, path + ".name", server.getId(), "is missing");
            } else if (!name.contains("${")) {
                // like the repository origins, a value with a placeholder is not validated, this runs before
                // interpolation
                if (!TOKEN_HEADER_NAME.matcher(name).matches()) {
                    addViolation(
                            problems,
                            Severity.ERROR,
                            path + ".name",
                            server.getId(),
                            "must be a valid HTTP header name but found '" + name + "'");
                } else if (FORBIDDEN_TOKEN_HEADERS.contains(name.toLowerCase(Locale.ENGLISH))) {
                    addViolation(
                            problems,
                            Severity.ERROR,
                            path + ".name",
                            server.getId(),
                            "must not be the transport-controlled header " + name);
                } else if (name.regionMatches(true, 0, "Sec-", 0, 4)) {
                    // same rule as HttpTransporterUtils.isValidTokenHeaderName: HttpURLConnection drops Sec-* silently
                    addViolation(
                            problems,
                            Severity.ERROR,
                            path + ".name",
                            server.getId(),
                            "must not start with 'Sec-' but found '" + name + "'");
                } else if (!names.add(name.toLowerCase(Locale.ENGLISH))) {
                    addViolation(
                            problems,
                            Severity.ERROR,
                            path + ".name",
                            server.getId(),
                            "must be unique but found duplicate token header " + name);
                }
            }
            if (isEmpty(tokenHeader.getValue())) {
                addViolation(
                        problems,
                        Severity.WARNING,
                        path + ".value",
                        server.getId(),
                        "is missing, so the header is not sent");
            } else {
                validateTokenValue(problems, server, path + ".value", tokenHeader.getValue());
                if ("Authorization".equalsIgnoreCase(name)) {
                    authorization = path;
                }
            }
        }
        // only a token sent as Authorization replaces username and password; any other header goes along with them
        if (authorization != null && (!isEmpty(server.getUsername()) || !isEmpty(server.getPassword()))) {
            addViolation(
                    problems,
                    Severity.WARNING,
                    authorization,
                    server.getId(),
                    "is sent as the Authorization header together with username and/or password set; the token takes"
                            + " precedence and the username and password are ignored");
        }
    }

    private static void validateTokenValue(
            SettingsProblemCollector problems, Server server, String path, String token) {
        // same rule as HttpTransporterUtils.isValidTokenValue; the value is a secret, never put it in the message
        if (!token.contains("${")
                && (token.trim().isEmpty() || token.chars().anyMatch(c -> (c < 0x20 && c != '\t') || c > 0x7E))) {
            addViolation(
                    problems,
                    Severity.ERROR,
                    path,
                    server.getId(),
                    "must not be blank, and must contain only visible ASCII characters, spaces and tabs");
        }
    }

    /**
     * Parses a {@code <server><repositoryOrigins>} value the way the credential scoping does; see
     * {@code OriginBoundAuthenticationSelector#originOf(String)} in maven-core, which is the authority
     * on what an origin is. Returns {@code null} when the value is not a URI at all.
     */
    private static URI parseRepositoryOrigin(String value) {
        try {
            return new URI(value).parseServerAuthority();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /**
     * @return the reason why no origin can be derived from the given value, or {@code null} if one can
     */
    private static String invalidRepositoryOriginReason(String value) {
        URI uri = parseRepositoryOrigin(value);
        if (uri == null) {
            return "must be a repository origin of the form scheme://host[:port] but found '" + value + "'";
        }
        if (uri.getScheme() == null) {
            return "must start with a scheme, for example https://repo.example.org, but found '" + value + "'";
        }
        if (uri.getHost() == null) {
            return "must name a host, for example https://repo.example.org, but found '" + value + "'";
        }
        if (uri.getUserInfo() != null) {
            return "must not carry user information but found '" + value + "'";
        }
        return null;
    }

    /**
     * @return the reason why parts of the given value are ignored, or {@code null} if it is a bare origin
     */
    private static String ignoredRepositoryOriginPartsReason(String value) {
        URI uri = parseRepositoryOrigin(value);
        String path = uri.getRawPath();
        boolean extraPath = path != null && !path.isEmpty() && !"/".equals(path);
        if (!extraPath && uri.getRawQuery() == null && uri.getRawFragment() == null) {
            return null;
        }
        return "is a repository origin, not a repository URL; only '" + uri.getScheme() + "://" + uri.getAuthority()
                + "' of '" + value + "' is used";
    }

    // ----------------------------------------------------------------------
    // Field validation
    // ----------------------------------------------------------------------

    /**
     * Asserts:
     * <p/>
     * <ul>
     * <li><code>string.length != null</code>
     * <li><code>string.length > 0</code>
     * </ul>
     */
    private static boolean validateStringNotEmpty(
            SettingsProblemCollector problems, String fieldName, String string, String sourceHint) {
        if (!validateNotNull(problems, fieldName, string, sourceHint)) {
            return false;
        }

        if (string.length() > 0) {
            return true;
        }

        addViolation(problems, Severity.ERROR, fieldName, sourceHint, "is missing");

        return false;
    }

    /**
     * Asserts:
     * <p/>
     * <ul>
     * <li><code>string != null</code>
     * </ul>
     */
    private static boolean validateNotNull(
            SettingsProblemCollector problems, String fieldName, Object object, String sourceHint) {
        if (object != null) {
            return true;
        }

        addViolation(problems, Severity.ERROR, fieldName, sourceHint, "is missing");

        return false;
    }

    private static boolean validateBannedCharacters(
            SettingsProblemCollector problems,
            String fieldName,
            Severity severity,
            String string,
            String sourceHint,
            String banned) {
        if (string != null) {
            for (int i = string.length() - 1; i >= 0; i--) {
                if (banned.indexOf(string.charAt(i)) >= 0) {
                    addViolation(
                            problems,
                            severity,
                            fieldName,
                            sourceHint,
                            "must not contain any of these characters " + banned + " but found " + string.charAt(i));
                    return false;
                }
            }
        }

        return true;
    }

    private static void addViolation(
            SettingsProblemCollector problems, Severity severity, String fieldName, String sourceHint, String message) {
        StringBuilder buffer = new StringBuilder(256);
        buffer.append('\'').append(fieldName).append('\'');

        if (sourceHint != null) {
            buffer.append(" for ").append(sourceHint);
        }

        buffer.append(' ').append(message);

        problems.add(severity, buffer.toString(), -1, -1, null);
    }
}
