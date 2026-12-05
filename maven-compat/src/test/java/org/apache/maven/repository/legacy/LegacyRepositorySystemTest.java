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
package org.apache.maven.repository.legacy;

import javax.inject.Inject;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.artifact.repository.ArtifactRepositoryPolicy;
import org.apache.maven.artifact.repository.Authentication;
import org.apache.maven.repository.ArtifactTransferFailedException;
import org.apache.maven.repository.RepositorySystem;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.TokenHeader;
import org.codehaus.plexus.testing.PlexusTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests {@link LegacyRepositorySystem}.
 *
 * @author Benjamin Bentmann
 */
@PlexusTest
public class LegacyRepositorySystemTest {

    @Inject
    private RepositorySystem repositorySystem;

    @Test
    public void testThatLocalRepositoryWithSpacesIsProperlyHandled() throws Exception {
        File basedir = new File("target/spacy path").getAbsoluteFile();
        ArtifactRepository repo = repositorySystem.createLocalRepository(basedir);
        assertEquals(basedir, new File(repo.getBasedir()));
    }

    @Test
    public void testAuthenticationHandling() throws Exception {
        Server server = new Server();
        server.setId("repository");
        server.setUsername("jason");
        server.setPassword("abc123");
        server.setToken("tok3n");
        TokenHeader tokenHeader = new TokenHeader();
        tokenHeader.setName("Private-Token");
        tokenHeader.setValue("t0ken");
        server.addTokenHeader(tokenHeader);

        ArtifactRepository repository =
                repositorySystem.createArtifactRepository("repository", "http://foo", null, null, null);
        repositorySystem.injectAuthentication(Arrays.asList(repository), Arrays.asList(server));
        Authentication authentication = repository.getAuthentication();
        assertNotNull(authentication);
        assertEquals("jason", authentication.getUsername());
        assertEquals("abc123", authentication.getPassword());
        Map<String, String> tokenHeaders = new LinkedHashMap<>();
        tokenHeaders.put("Authorization", "Bearer tok3n");
        tokenHeaders.put("Private-Token", "t0ken");
        assertEquals(tokenHeaders, authentication.getTokenHeaders());
    }

    @Test
    void testRetrieveHonorsConfiguredFailChecksumPolicy(@TempDir File tempDir) throws Exception {
        File remoteBase = new File(tempDir, "remote");
        remoteBase.mkdirs();
        File remoteFile = new File(remoteBase, "sample.txt");
        Files.write(remoteFile.toPath(), "content".getBytes());
        Files.write(
                new File(remoteBase, "sample.txt.sha1").toPath(),
                "0000000000000000000000000000000000000000".getBytes());

        ArtifactRepositoryPolicy failPolicy = new ArtifactRepositoryPolicy(
                true, ArtifactRepositoryPolicy.UPDATE_POLICY_ALWAYS, ArtifactRepositoryPolicy.CHECKSUM_POLICY_FAIL);
        ArtifactRepository repository = repositorySystem.createArtifactRepository(
                "test", "file://" + remoteBase.getAbsolutePath(), null, failPolicy, failPolicy);

        File destination = new File(tempDir, "sample.txt");

        assertThrows(
                ArtifactTransferFailedException.class,
                () -> repositorySystem.retrieve(repository, destination, "sample.txt", null));
    }
}
