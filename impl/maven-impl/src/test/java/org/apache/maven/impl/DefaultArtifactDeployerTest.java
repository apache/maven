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
package org.apache.maven.impl;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.api.Session;
import org.apache.maven.api.services.ArtifactDeployerRequest;
import org.apache.maven.impl.standalone.ApiRunner;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.deployment.DeployRequest;
import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * Checks which repository reaches the resolver when the settings define credentials, a proxy or a mirror.
 */
class DefaultArtifactDeployerTest {

    private static final String URL = "https://repo.example/releases";

    private static final Authentication CREDENTIALS = new AuthenticationBuilder()
            .addUsername("user")
            .addPassword("secret")
            .build();

    private static final String SERVER = """
            <servers>
              <server>
                <id>target</id>
                <username>user</username>
                <password>secret</password>
                %s
              </server>
            </servers>
            """;

    @TempDir
    Path tempDir;

    @Test
    void appliesServerCredentials() throws Exception {
        assertEquals(CREDENTIALS, deploy(SERVER.formatted("")).getAuthentication());
    }

    @Test
    void withholdsCredentialsBoundToAnotherOrigin() throws Exception {
        String settings = SERVER.formatted("""
                <repositoryOrigins>
                  <repositoryOrigin>https://other.example</repositoryOrigin>
                </repositoryOrigins>
                """);

        assertNull(deploy(settings).getAuthentication());
    }

    @Test
    void appliesProxy() throws Exception {
        Proxy proxy = deploy("""
                <proxies>
                  <proxy>
                    <id>proxy</id>
                    <protocol>https</protocol>
                    <host>proxy.example</host>
                    <port>8080</port>
                  </proxy>
                </proxies>
                """).getProxy();

        assertEquals(new Proxy("https", "proxy.example", 8080), proxy);
    }

    @Test
    void doesNotRedirectToMirror() throws Exception {
        RemoteRepository repository = deploy(SERVER.formatted("") + """
                <mirrors>
                  <mirror>
                    <id>mirror</id>
                    <url>https://mirror.example/</url>
                    <mirrorOf>*</mirrorOf>
                  </mirror>
                </mirrors>
                """);

        assertEquals("target", repository.getId());
        assertEquals(URL, repository.getUrl());
        assertEquals(CREDENTIALS, repository.getAuthentication());
    }

    /**
     * Deploys to a bare repository with the given settings and returns the repository passed to the resolver.
     */
    private RemoteRepository deploy(String settings) throws Exception {
        InternalSession session = spy(InternalSession.from(createSession(settings)));
        RepositorySystem repositorySystem = spy(session.getRepositorySystem());
        doReturn(repositorySystem).when(session).getRepositorySystem();
        doReturn(null).when(repositorySystem).deploy(any(), any());

        new DefaultArtifactDeployer()
                .deploy(ArtifactDeployerRequest.build(
                        session, session.createRemoteRepository("target", URL), List.of()));

        ArgumentCaptor<DeployRequest> request = ArgumentCaptor.forClass(DeployRequest.class);
        verify(repositorySystem).deploy(any(), request.capture());
        return request.getValue().getRepository();
    }

    private Session createSession(String settings) throws Exception {
        Files.createDirectories(tempDir.resolve(".m2"));
        Files.writeString(tempDir.resolve(".m2/settings.xml"), "<settings>" + settings + "</settings>");
        String oldHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", tempDir.toString());
            return ApiRunner.createSession(null, tempDir.resolve("local-repo"), ApiRunner.SecurityMode.NONE);
        } finally {
            System.setProperty("user.home", oldHome);
        }
    }
}
