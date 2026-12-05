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
package org.apache.maven.internal.aether;

import javax.inject.Inject;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import org.apache.maven.RepositoryUtils;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.bridge.MavenRepositorySystem;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.internal.RepositorySystemSessionFactory;
import org.apache.maven.settings.Mirror;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.TokenHeader;
import org.codehaus.plexus.logging.Logger;
import org.codehaus.plexus.testing.PlexusTest;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.AuthenticationSelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.junit.jupiter.api.Test;

import static org.codehaus.plexus.testing.PlexusExtension.getBasedir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * UT for {@link DefaultRepositorySystemSessionFactory}, focused on how server credentials are scoped
 * to repository origins.
 */
@PlexusTest
class DefaultRepositorySystemSessionFactoryTest {

    @Inject
    private RepositorySystemSessionFactory systemSessionFactory;

    @Inject
    private MavenRepositorySystem mavenRepositorySystem;

    @Test
    void credentialsServedForOriginDeclaredOnlyByServer() throws Exception {
        MavenExecutionRequest request = requestWithServer(
                serverWithRepositoryOrigins("internal", "https://repo.example.org", "https://mirror.example.org:8443"));

        AuthenticationSelector selector = authenticationSelector(request);

        assertNotNull(selector.getAuthentication(repository("internal", "https://repo.example.org/releases/")));
        assertNotNull(selector.getAuthentication(repository("internal", "https://mirror.example.org:8443/repo/")));
        assertNull(selector.getAuthentication(repository("internal", "https://evil.example.org/releases/")));
    }

    @Test
    void credentialsServedForOriginDeclaredOnlyByServerInStrictScope() throws Exception {
        MavenExecutionRequest request =
                requestWithServer(serverWithRepositoryOrigins("internal", "https://repo.example.org"));
        request.setSystemProperties(strictCredentialScope());

        AuthenticationSelector selector = authenticationSelector(request);

        assertNotNull(selector.getAuthentication(repository("internal", "https://repo.example.org/releases/")));
        assertNull(selector.getAuthentication(repository("internal", "https://evil.example.org/releases/")));
    }

    @Test
    void serverWithoutRepositoryOriginsIsRefusedInStrictScope() throws Exception {
        MavenExecutionRequest request = requestWithServer(serverWithRepositoryOrigins("internal"));
        request.setSystemProperties(strictCredentialScope());

        AuthenticationSelector selector = authenticationSelector(request);

        assertNull(selector.getAuthentication(repository("internal", "https://repo.example.org/releases/")));
    }

    @Test
    void serverRepositoryOriginsAddToMirrorOrigins() throws Exception {
        MavenExecutionRequest request =
                requestWithServer(serverWithRepositoryOrigins("internal", "https://repo.example.org"));
        Mirror mirror = new Mirror();
        mirror.setId("internal");
        mirror.setUrl("https://mirror.example.org/repo/");
        mirror.setMirrorOf("*");
        request.setMirrors(new ArrayList<>(Collections.singletonList(mirror)));

        AuthenticationSelector selector = authenticationSelector(request);

        assertNotNull(selector.getAuthentication(repository("internal", "https://mirror.example.org/repo/")));
        assertNotNull(selector.getAuthentication(repository("internal", "https://repo.example.org/releases/")));
        assertNull(selector.getAuthentication(repository("internal", "https://evil.example.org/releases/")));
    }

    @Test
    void malformedServerRepositoryOriginIsIgnored() throws Exception {
        MavenExecutionRequest request = requestWithServer(serverWithRepositoryOrigins("internal", "not an origin"));
        request.setSystemProperties(strictCredentialScope());

        AuthenticationSelector selector = authenticationSelector(request);

        assertNull(selector.getAuthentication(repository("internal", "https://repo.example.org/releases/")));
    }

    @Test
    void sessionWarnsAboutEncryptedServerPasswordThatCannotBeDecrypted() throws Exception {
        Logger logger = mock(Logger.class);
        Field loggerField = DefaultRepositorySystemSessionFactory.class.getDeclaredField("logger");
        loggerField.setAccessible(true);
        Object originalLogger = loggerField.get(systemSessionFactory);
        String originalSecurityFile = System.getProperty("settings.security");
        Server server = serverWithRepositoryOrigins("internal");
        server.setPassword("{ZQHnV2v+3uIHFAJOvC3lR5UwUrt286ghwSlMVyZecU8=}");
        try {
            // no settings security file, so nothing can be decrypted, whatever the user home holds
            System.setProperty("settings.security", new File(getBasedir(), "target/no-such-file.xml").getPath());
            loggerField.set(systemSessionFactory, logger);

            authenticationSelector(requestWithServer(server));
        } finally {
            loggerField.set(systemSessionFactory, originalLogger);
            if (originalSecurityFile == null) {
                System.clearProperty("settings.security");
            } else {
                System.setProperty("settings.security", originalSecurityFile);
            }
        }

        verify(logger)
                .warn("Could not decrypt the password of server internal, using it as written in the settings;"
                        + " run with -X for the cause");
    }

    @Test
    void encryptedPasswordLeftUndecryptedIsWarnedAbout() {
        Logger logger = mock(Logger.class);
        String encrypted = "{ZQHnV2v+3uIHFAJOvC3lR5UwUrt286ghwSlMVyZecU8=}";

        DefaultRepositorySystemSessionFactory.warnIfNotDecrypted(
                logger, "password of server internal", encrypted, encrypted);

        verify(logger)
                .warn("Could not decrypt the password of server internal, using it as written in the settings;"
                        + " run with -X for the cause");
    }

    @Test
    void decryptedOrPlainValuesAreNotWarnedAbout() {
        Logger logger = mock(Logger.class);

        DefaultRepositorySystemSessionFactory.warnIfNotDecrypted(
                logger, "password of server internal", "{ZQHnV2v+3uIHFAJOvC3lR5UwUrt286ghwSlMVyZecU8=}", "secret");
        for (String plain : new String[] {null, "abc123", "${env.TOKEN}", "{DESede}y+qq4Cg==", "a{b}c"}) {
            DefaultRepositorySystemSessionFactory.warnIfNotDecrypted(
                    logger, "password of server internal", plain, plain);
        }

        verifyNoInteractions(logger);
    }

    @Test
    void bearerTokenReachesSessionAndLegacyRepositoryPath() throws Exception {
        Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
        server.setToken("tok3n");
        assertTokenHeadersRoundTrip(server, "Authorization", "Bearer tok3n");
    }

    @Test
    void customTokenHeaderReachesSessionAndLegacyRepositoryPath() throws Exception {
        Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
        server.addTokenHeader(tokenHeader("Private-Token", "tok3n"));
        assertTokenHeadersRoundTrip(server, "Private-Token", "tok3n");
    }

    @Test
    void multipleTokenHeadersReachSessionAndLegacyRepositoryPath() throws Exception {
        Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
        server.setToken("tok3n");
        server.addTokenHeader(tokenHeader("CF-Access-Client-Id", "id"));
        server.addTokenHeader(tokenHeader("CF-Access-Client-Secret", "s3cret"));
        assertTokenHeadersRoundTrip(
                server,
                "Authorization",
                "Bearer tok3n",
                "CF-Access-Client-Id",
                "id",
                "CF-Access-Client-Secret",
                "s3cret");
    }

    @Test
    void tokenHeaderWithEmptyValueIsNotSent() throws Exception {
        Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
        server.addTokenHeader(tokenHeader("Private-Token", ""));
        server.addTokenHeader(tokenHeader("Job-Token", "tok3n"));
        assertTokenHeadersRoundTrip(server, "Job-Token", "tok3n");
    }

    @Test
    void tokenHeaderNameIsValidatedWithResolverRules() throws Exception {
        // dropped by the JDK HttpClient (Proxy-*) and HttpURLConnection (Sec-*), in any letter case
        for (String name : new String[] {"Proxy-Token", "proxy-authorization", "Sec-Token", "sec-fetch-mode", "Host"}) {
            IllegalArgumentException e = assertInvalidTokens(tokenHeader(name, "s3cret"));
            assertEquals(
                    "Invalid token header name '" + name + "' for server internal: it must be a valid HTTP header"
                            + " name, not one the HTTP transports control or drop (such as Host, Proxy-* or Sec-*)",
                    e.getMessage());
        }
        assertInvalidTokens(tokenHeader("Private Token", "s3cret"));
        assertInvalidTokens(tokenHeader(null, "s3cret"));

        // only the prefix is rejected
        for (String name : new String[] {"X-Proxy-Token", "Proxyish", "X-Sec-Token", "Secret-Token"}) {
            Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
            server.addTokenHeader(tokenHeader(name, "tok3n"));
            assertTokenHeadersRoundTrip(server, name, "tok3n");
        }
    }

    @Test
    void tokenValueIsValidatedWithResolverRules() throws Exception {
        for (String value : new String[] {"  ", "s3c\nret", "s3c\u00E9ret"}) {
            IllegalArgumentException e = assertInvalidTokens(tokenHeader("Private-Token", value));
            assertEquals(
                    "Invalid value of token header Private-Token for server internal: it must not be blank, and must"
                            + " contain only visible ASCII characters, spaces and tabs",
                    e.getMessage());

            Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
            server.setToken(value);
            e = assertThrowsExactly(
                    IllegalArgumentException.class,
                    () -> systemSessionFactory.newRepositorySessionBuilder(requestWithServer(server)));
            assertEquals(
                    "Invalid token for server internal: it must not be blank, and must contain only visible ASCII"
                            + " characters, spaces and tabs",
                    e.getMessage());
        }
    }

    private IllegalArgumentException assertInvalidTokens(TokenHeader... tokenHeaders) throws Exception {
        Server server = serverWithRepositoryOrigins("internal", "https://repo.example.org");
        for (TokenHeader tokenHeader : tokenHeaders) {
            server.addTokenHeader(tokenHeader);
        }
        MavenExecutionRequest request = requestWithServer(server);
        IllegalArgumentException e = assertThrowsExactly(
                IllegalArgumentException.class, () -> systemSessionFactory.newRepositorySessionBuilder(request));
        assertFalse(e.getMessage().contains("s3cret"), "the token must not be in the message: " + e.getMessage());
        return e;
    }

    private static TokenHeader tokenHeader(String name, String value) {
        TokenHeader tokenHeader = new TokenHeader();
        tokenHeader.setName(name);
        tokenHeader.setValue(value);
        return tokenHeader;
    }

    /**
     * @param expected header name and full header value pairs
     */
    private void assertTokenHeadersRoundTrip(Server server, String... expected) throws Exception {
        Map<String, String> expectedHeaders = new LinkedHashMap<>();
        for (int i = 0; i < expected.length; i += 2) {
            expectedHeaders.put(expected[i], expected[i + 1]);
        }
        server.setUsername(null);
        server.setPassword(null);
        RepositorySystemSession session = systemSessionFactory
                .newRepositorySessionBuilder(requestWithServer(server))
                .build();

        // settings -> session
        RemoteRepository repo = repository("internal", "https://repo.example.org/releases/");
        repo = new RemoteRepository.Builder(repo)
                .setAuthentication(session.getAuthenticationSelector().getAuthentication(repo))
                .build();
        assertTokenHeaders(session, repo, expectedHeaders);

        // session -> ArtifactRepository, as handed to older plugins
        ArtifactRepository artifactRepository = mavenRepositorySystem.createRepository(
                "https://repo.example.org/releases/", "internal", true, null, false, null, null);
        mavenRepositorySystem.injectAuthentication(session, Collections.singletonList(artifactRepository));
        assertEquals(expectedHeaders, artifactRepository.getAuthentication().getTokenHeaders());

        // ArtifactRepository -> RemoteRepository, as done by those plugins; must not become "Bearer Bearer ..."
        assertTokenHeaders(session, RepositoryUtils.toRepo(artifactRepository), expectedHeaders);
    }

    private static void assertTokenHeaders(
            RepositorySystemSession session, RemoteRepository repo, Map<String, String> expectedHeaders) {
        try (AuthenticationContext authCtx = AuthenticationContext.forRepository(session, repo)) {
            assertEquals(
                    String.join(",", expectedHeaders.keySet()), authCtx.get(AuthenticationContext.HTTP_TOKEN_HEADERS));
            expectedHeaders.forEach((header, value) ->
                    assertEquals(value, authCtx.get(AuthenticationContext.HTTP_TOKEN_VALUE_PREFIX + header)));
        }
    }

    private static Properties strictCredentialScope() {
        Properties properties = new Properties();
        properties.put(
                DefaultRepositorySystemSessionFactory.MAVEN_REPOSITORY_CREDENTIAL_SCOPE,
                OriginBoundAuthenticationSelector.SCOPE_STRICT);
        return properties;
    }

    private static Server serverWithRepositoryOrigins(String id, String... repositoryOrigins) {
        Server server = new Server();
        server.setId(id);
        server.setUsername("jason");
        server.setPassword("abc123");
        server.setRepositoryOrigins(new ArrayList<>(Arrays.asList(repositoryOrigins)));
        return server;
    }

    private MavenExecutionRequest requestWithServer(Server server) throws Exception {
        MavenExecutionRequest request = new DefaultMavenExecutionRequest();
        request.setLocalRepository(getLocalRepository());
        request.setServers(new ArrayList<>(Collections.singletonList(server)));
        return request;
    }

    private AuthenticationSelector authenticationSelector(MavenExecutionRequest request) {
        return systemSessionFactory.newRepositorySessionBuilder(request).build().getAuthenticationSelector();
    }

    private static RemoteRepository repository(String id, String url) {
        return new RemoteRepository.Builder(id, "default", url).build();
    }

    private ArtifactRepository getLocalRepository() throws Exception {
        File repoDir = new File(getBasedir(), "target/local-repo").getAbsoluteFile();
        return mavenRepositorySystem.createLocalRepository(null, repoDir);
    }
}
