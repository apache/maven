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

import java.util.ArrayList;
import java.util.List;

import org.apache.maven.settings.Mirror;
import org.apache.maven.settings.Profile;
import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Repository;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.TokenHeader;
import org.apache.maven.settings.building.SettingsProblem.Severity;
import org.apache.maven.settings.building.SettingsProblemCollector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 */
class DefaultSettingsValidatorTest {

    private DefaultSettingsValidator validator;

    @BeforeEach
    void setUp() throws Exception {
        validator = new DefaultSettingsValidator();
    }

    @AfterEach
    void tearDown() throws Exception {
        validator = null;
    }

    private void assertContains(String msg, String substring) {
        assertTrue(msg.contains(substring), "\"" + substring + "\" was not found in: " + msg);
    }

    @Test
    void testValidate() {
        Settings model = new Settings();
        Profile prof = new Profile();
        prof.setId("xxx");
        model.addProfile(prof);
        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(model, problems);
        assertEquals(0, problems.messages.size());

        Repository repo = new Repository(org.apache.maven.api.settings.Repository.newInstance(false));
        prof.addRepository(repo);
        problems = new SimpleProblemCollector();
        validator.validate(model, problems);
        assertEquals(2, problems.messages.size());

        repo.setUrl("http://xxx.xxx.com");
        problems = new SimpleProblemCollector();
        validator.validate(model, problems);
        assertEquals(1, problems.messages.size());

        repo.setId("xxx");
        problems = new SimpleProblemCollector();
        validator.validate(model, problems);
        assertEquals(0, problems.messages.size());
    }

    @Test
    void testValidateMirror() throws Exception {
        Settings settings = new Settings();
        Mirror mirror = new Mirror();
        mirror.setId("local");
        settings.addMirror(mirror);
        mirror = new Mirror();
        mirror.setId("illegal\\:/chars");
        mirror.setUrl("http://void");
        mirror.setMirrorOf("void");
        settings.addMirror(mirror);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(4, problems.messages.size());
        assertContains(problems.messages.get(0), "'mirrors.mirror.id' must not be 'local'");
        assertContains(problems.messages.get(1), "'mirrors.mirror.url' for local is missing");
        assertContains(problems.messages.get(2), "'mirrors.mirror.mirrorOf' for local is missing");
        assertContains(problems.messages.get(3), "'mirrors.mirror.id' must not contain any of these characters");
    }

    @Test
    void testValidateRepository() throws Exception {
        Profile profile = new Profile();
        Repository repo = new Repository();
        repo.setId("local");
        profile.addRepository(repo);
        repo = new Repository();
        repo.setId("illegal\\:/chars");
        repo.setUrl("http://void");
        profile.addRepository(repo);
        Settings settings = new Settings();
        settings.addProfile(profile);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(3, problems.messages.size());
        assertContains(
                problems.messages.get(0), "'profiles.profile[default].repositories.repository.id' must not be 'local'");
        assertContains(
                problems.messages.get(1),
                "'profiles.profile[default].repositories.repository.url' for local is missing");
        assertContains(
                problems.messages.get(2),
                "'profiles.profile[default].repositories.repository.id' must not contain any of these characters");
    }

    @Test
    void testValidateUniqueServerId() throws Exception {
        Settings settings = new Settings();
        Server server1 = new Server();
        server1.setId("test");
        settings.addServer(server1);
        Server server2 = new Server();
        server2.setId("test");
        settings.addServer(server2);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0), "'servers.server.id' must be unique but found duplicate server with id test");
    }

    @Test
    void testValidateUniqueProfileId() throws Exception {
        Settings settings = new Settings();
        Profile profile1 = new Profile();
        profile1.setId("test");
        settings.addProfile(profile1);
        Profile profile2 = new Profile();
        profile2.setId("test");
        settings.addProfile(profile2);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'profiles.profile.id' must be unique but found duplicate profile with id test");
    }

    @Test
    void testValidateUniqueRepositoryId() throws Exception {
        Settings settings = new Settings();
        Profile profile = new Profile();
        profile.setId("pro");
        settings.addProfile(profile);
        Repository repo1 = new Repository();
        repo1.setUrl("http://apache.org/");
        repo1.setId("test");
        profile.addRepository(repo1);
        Repository repo2 = new Repository();
        repo2.setUrl("http://apache.org/");
        repo2.setId("test");
        profile.addRepository(repo2);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'profiles.profile[pro].repositories.repository.id' must be unique"
                        + " but found duplicate repository with id test");
    }

    @Test
    void testValidateUniqueProxyId() throws Exception {
        Settings settings = new Settings();
        Proxy proxy = new Proxy();
        String id = "foo";
        proxy.setId(id);
        proxy.setHost("www.example.com");
        settings.addProxy(proxy);
        settings.addProxy(proxy);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'proxies.proxy.id' must be unique" + " but found duplicate proxy with id " + id);
    }

    @Test
    void testValidateProxy() throws Exception {
        Settings settings = new Settings();
        Proxy proxy1 = new Proxy();
        settings.addProxy(proxy1);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "'proxies.proxy.host' for default is missing");
    }

    @Test
    void testValidateServerIdAlias() {
        Settings settings = new Settings();
        Server server = new Server();
        server.setId("server-1");
        server.addAlias("server-1");
        settings.addServer(server);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].aliases[0]' for server-1 must be unique across all server ids and aliases but found duplicate alias server-1");
    }

    @Test
    void testMultipleUsageOfAliases() {
        Settings settings = new Settings();

        Server server1 = new Server();
        server1.setId("server-1");
        server1.addAlias("alias-1");
        settings.addServer(server1);

        Server server2 = new Server();
        server2.setId("server-2");
        server2.addAlias("alias-1");
        settings.addServer(server2);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[1].aliases[0]' for server-2 must be unique across all server ids and aliases but found duplicate alias alias-1");
    }

    @Test
    void testValidateServerIdAliasesWithEmptyValue() {
        Settings settings = new Settings();
        Server server = new Server();
        server.setId("server-1");
        server.addAlias("");
        settings.addServer(server);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "'servers.server[0].aliases[0]' for server-1 is missing");
    }

    @Test
    void testValidateServerRepositoryOrigins() {
        SimpleProblemCollector problems = validateRepositoryOrigins(
                "https://repo.example.org", "https://mirror.example.org:8443", "HTTP://Repo.Example.Org:80");
        assertEquals(0, problems.messages.size());
    }

    @Test
    void testValidateServerRepositoryOriginWithoutScheme() {
        SimpleProblemCollector problems = validateRepositoryOrigins("repo.example.org");
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].repositoryOrigins[0]' for server-1 must start with a scheme,"
                        + " for example https://repo.example.org, but found 'repo.example.org'");
    }

    @Test
    void testValidateServerRepositoryOriginWithoutHost() {
        SimpleProblemCollector problems = validateRepositoryOrigins("file:/tmp/repo");
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "must name a host");
    }

    @Test
    void testValidateServerRepositoryOriginWithUserInfo() {
        SimpleProblemCollector problems = validateRepositoryOrigins("https://user:pwd@repo.example.org");
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "must not carry user information");
    }

    @Test
    void testValidateServerRepositoryOriginEmpty() {
        SimpleProblemCollector problems = validateRepositoryOrigins("");
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "'servers.server[0].repositoryOrigins[0]' for server-1 is missing");
    }

    @Test
    void testValidateServerRepositoryOriginWithPath() {
        SimpleProblemCollector problems = validateRepositoryOrigins("https://repo.example.org/releases/");
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "is a repository origin, not a repository URL; only 'https://repo.example.org'"
                        + " of 'https://repo.example.org/releases/' is used");
    }

    @Test
    void testValidateServerRepositoryOriginWithPlaceholderIsNotValidated() {
        // this validator runs before the settings are interpolated
        SimpleProblemCollector problems = validateRepositoryOrigins("${env.REPO_URL}");
        assertEquals(0, problems.messages.size());
    }

    @Test
    void testValidateServerAuthorizationTokenWithUsernameIsWarnedAbout() {
        assertEquals(0, validateToken("token", null, null, null).messages.size());
        assertEquals(0, validateToken(null, null, "user", "pwd").messages.size());

        SimpleProblemCollector problems = validateToken("token", null, "user", null);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].token' for server-1 is sent as the Authorization header together with username");
        assertEquals(1, validateToken("token", null, null, "pwd").messages.size());
        assertEquals(1, validateToken("token", null, "user", "pwd").messages.size());

        problems = validateToken("Bearer token", "authorization", "user", "pwd");
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].tokenHeaders.tokenHeader[0]' for server-1 is sent as the Authorization header");
    }

    @Test
    void testValidateServerCustomTokenHeaderGoesAlongWithUsername() {
        assertEquals(
                0,
                validateToken("token", "Private-Token", "user", "pwd").messages.size());
    }

    @Test
    void testValidateServerTokenHeaderName() {
        assertEquals(0, validateToken("token", "Job-Token", null, null).messages.size());
        // validated only after interpolation
        assertEquals(
                0,
                validateToken("token", "${env.TOKEN_HEADER}", null, null)
                        .messages
                        .size());

        SimpleProblemCollector problems = validateToken("token", "Private Token", null, null);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].tokenHeaders.tokenHeader[0].name' for server-1 must be a valid HTTP header name"
                        + " but found 'Private Token'");

        problems = validateToken("token", "proxy-authorization", null, null);
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "must not be the transport-controlled header proxy-authorization");

        // dropped by HttpURLConnection
        problems = validateToken("token", "Via", null, null);
        assertEquals(1, problems.messages.size());
        assertContains(problems.messages.get(0), "must not be the transport-controlled header Via");

        // Sec-* is dropped by HttpURLConnection too, in any letter case
        for (String name : new String[] {"Sec-Token", "sec-fetch-mode", "SEC-X"}) {
            problems = validateToken("token", name, null, null);
            assertEquals(1, problems.messages.size(), name);
            assertContains(
                    problems.messages.get(0),
                    "'servers.server[0].tokenHeaders.tokenHeader[0].name' for server-1 must not start with 'Sec-'"
                            + " but found '" + name + "'");
        }
        assertEquals(
                0, validateToken("token", "X-Sec-Token", null, null).messages.size());
        assertEquals(
                0, validateToken("token", "Secret-Token", null, null).messages.size());

        problems = validateToken("token", "", null, null);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].tokenHeaders.tokenHeader[0].name' for server-1 is missing");
    }

    @Test
    void testValidateServerTokenValue() {
        assertEquals(
                0, validateToken("Bearer\tab c!~", null, null, null).messages.size());
        // validated only after interpolation
        assertEquals(0, validateToken("${env.TOKEN}", null, null, null).messages.size());

        for (String token : new String[] {"  ", "tok\nen", "tok\u007Fen", "tok\u00E9n"}) {
            SimpleProblemCollector problems = validateToken(token, null, null, null);
            assertEquals(1, problems.messages.size(), token);
            assertContains(
                    problems.messages.get(0),
                    "'servers.server[0].token' for server-1 must not be blank, and must contain only visible ASCII"
                            + " characters, spaces and tabs");

            problems = validateToken(token, "Private-Token", null, null);
            assertEquals(1, problems.messages.size(), token);
            assertContains(
                    problems.messages.get(0),
                    "'servers.server[0].tokenHeaders.tokenHeader[0].value' for server-1 must not be blank");
        }
    }

    @Test
    void testValidateServerTokenHeaderWithoutValueIsWarnedAbout() {
        SimpleProblemCollector problems = validateToken(null, "Private-Token", null, null);
        assertEquals(1, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].tokenHeaders.tokenHeader[0].value' for server-1 is missing, so the header is not"
                        + " sent");
    }

    @Test
    void testValidateServerMultipleTokenHeaders() {
        Server server = server(null, null, null, null);
        server.setToken("token");
        server.addTokenHeader(tokenHeader("CF-Access-Client-Id", "id"));
        server.addTokenHeader(tokenHeader("CF-Access-Client-Secret", "secret"));
        assertEquals(0, validate(server).messages.size());

        // the transports reject the same header twice, in any letter case; the token is sent as Authorization
        server.addTokenHeader(tokenHeader("cf-access-client-id", "id"));
        server.addTokenHeader(tokenHeader("Authorization", "Basic abc"));
        SimpleProblemCollector problems = validate(server);
        assertEquals(2, problems.messages.size());
        assertContains(
                problems.messages.get(0),
                "'servers.server[0].tokenHeaders.tokenHeader[2].name' for server-1 must be unique but found duplicate"
                        + " token header cf-access-client-id");
        assertContains(
                problems.messages.get(1),
                "'servers.server[0].tokenHeaders.tokenHeader[3].name' for server-1 must be unique but found duplicate"
                        + " token header Authorization");
    }

    /**
     * Validates a server with the token sent as bearer token without {@code tokenHeader}, else in that header.
     */
    private SimpleProblemCollector validateToken(String token, String tokenHeader, String username, String password) {
        return validate(server(token, tokenHeader, username, password));
    }

    private static Server server(String token, String tokenHeader, String username, String password) {
        Server server = new Server();
        server.setId("server-1");
        if (tokenHeader == null) {
            server.setToken(token);
        } else {
            server.addTokenHeader(tokenHeader(tokenHeader, token));
        }
        server.setUsername(username);
        server.setPassword(password);
        return server;
    }

    private static TokenHeader tokenHeader(String name, String value) {
        TokenHeader tokenHeader = new TokenHeader();
        tokenHeader.setName(name);
        tokenHeader.setValue(value);
        return tokenHeader;
    }

    private SimpleProblemCollector validate(Server server) {
        Settings settings = new Settings();
        settings.addServer(server);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        return problems;
    }

    private SimpleProblemCollector validateRepositoryOrigins(String... repositoryOrigins) {
        Settings settings = new Settings();
        Server server = new Server();
        server.setId("server-1");
        for (String repositoryOrigin : repositoryOrigins) {
            server.addRepositoryOrigin(repositoryOrigin);
        }
        settings.addServer(server);

        SimpleProblemCollector problems = new SimpleProblemCollector();
        validator.validate(settings, problems);
        return problems;
    }

    private static class SimpleProblemCollector implements SettingsProblemCollector {

        List<String> messages = new ArrayList<>();

        @Override
        public void add(Severity severity, String message, int line, int column, Exception cause) {
            messages.add(message);
        }
    }
}
