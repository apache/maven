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
package org.apache.maven.impl.resolver;

import java.util.List;

import org.apache.maven.api.services.ModelBuilder;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.impl.ArtifactResolver;
import org.eclipse.aether.impl.RepositoryEventDispatcher;
import org.eclipse.aether.impl.VersionResolver;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactDescriptorException;
import org.eclipse.aether.resolution.ArtifactDescriptorRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.VersionRequest;
import org.eclipse.aether.resolution.VersionResult;
import org.eclipse.aether.transfer.ArtifactNotFoundException;
import org.eclipse.aether.transfer.RepositoryOfflineException;
import org.eclipse.aether.util.repository.SimpleArtifactDescriptorPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultArtifactDescriptorReaderTest {

    /**
     * Offline resolution of a POM that was never downloaded must not be treated as a missing descriptor,
     * even when the descriptor policy ignores missing descriptors.
     */
    @Test
    void offlineMissingPomIsNotIgnored() throws Exception {
        VersionResolver versionResolver = mock(VersionResolver.class);
        when(versionResolver.resolveVersion(any(), any())).thenAnswer(invocation -> {
            VersionRequest versionRequest = invocation.getArgument(1);
            VersionResult versionResult = new VersionResult(versionRequest);
            versionResult.setVersion(versionRequest.getArtifact().getVersion());
            return versionResult;
        });

        ArtifactResolver artifactResolver = mock(ArtifactResolver.class);
        RemoteRepository central =
                new RemoteRepository.Builder("central", "default", "https://repo.maven.apache.org/maven2/").build();
        Artifact pom = new DefaultArtifact("org.apache.maven", "maven-core", "pom", "3.8.4");
        when(artifactResolver.resolveArtifact(any(), any()))
                .thenThrow(new ArtifactResolutionException(
                        List.<ArtifactResult>of(),
                        "offline",
                        new ArtifactNotFoundException(
                                pom,
                                central,
                                "Cannot access central in offline mode",
                                new RepositoryOfflineException(central))));

        ModelBuilder modelBuilder = mock(ModelBuilder.class);
        RepositoryEventDispatcher dispatcher = mock(RepositoryEventDispatcher.class);

        DefaultArtifactDescriptorReader reader = new DefaultArtifactDescriptorReader(
                versionResolver, artifactResolver, modelBuilder, dispatcher, java.util.Map.of());

        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession();
        session.setArtifactDescriptorPolicy(new SimpleArtifactDescriptorPolicy(true, true));
        ArtifactDescriptorRequest request = new ArtifactDescriptorRequest(
                new DefaultArtifact("org.apache.maven", "maven-core", "", "jar", "3.8.4"), List.of(central), null);

        assertThrows(ArtifactDescriptorException.class, () -> reader.readArtifactDescriptor(session, request));
    }
}
