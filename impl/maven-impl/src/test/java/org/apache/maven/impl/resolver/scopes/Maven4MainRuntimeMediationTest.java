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
package org.apache.maven.impl.resolver.scopes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.maven.api.DependencyCoordinates;
import org.apache.maven.api.DependencyScope;
import org.apache.maven.api.Node;
import org.apache.maven.api.PathScope;
import org.apache.maven.api.Session;
import org.apache.maven.api.services.DependencyResolver;
import org.apache.maven.api.services.DependencyResolverRequest;
import org.apache.maven.impl.InternalSession;
import org.apache.maven.impl.standalone.ApiRunner;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.internal.impl.scope.ScopeManagerImpl;
import org.eclipse.aether.resolution.ArtifactDescriptorRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Maven4MainRuntimeMediationTest {
    @TempDir
    Path repository;

    @Test
    void runtimePathsMediateBeforeFiltering() throws Exception {
        Path systemJar = Files.createFile(repository.resolve("system.jar"));
        pom("shared", "1", "");
        pom("shared", "2", "");
        pom("provided-lib", "1", "");
        pom("test-lib", "1", dependency("shared", "1", "compile"));
        pom("compile-lib", "1", dependency("shared", "2", "compile") + dependency("provided-lib", "1", "compile"));
        pom(
                "root",
                "1",
                dependency("test-lib", "1", "test")
                        + dependency("compile-lib", "1", "compile")
                        + dependency("provided-lib", "1", "provided")
                        + """
                  <dependency><groupId>example</groupId><artifactId>system-lib</artifactId><version>1</version>
                    <scope>system</scope><systemPath>%s</systemPath></dependency>
                  """.formatted(systemJar));

        Session session = ApiRunner.createSession(null, repository, ApiRunner.SecurityMode.NONE);
        var internalSession = InternalSession.from(session);
        var repositorySession = internalSession.getSession();
        ((DefaultRepositorySystemSession) repositorySession).setOffline(true);

        var descriptor = internalSession
                .getRepositorySystem()
                .readArtifactDescriptor(
                        repositorySession,
                        new ArtifactDescriptorRequest(new DefaultArtifact("example:root:1"), List.of(), null));
        var dependencies = descriptor.getDependencies().stream()
                .map(internalSession::getDependency)
                .map(session::createDependencyCoordinates)
                .toList();

        assertEquals(
                Set.of("compile-lib:1:compile", "shared:1:compile"),
                flattened(session, dependencies, PathScope.MAIN_RUNTIME));
        assertEquals(
                Set.of(
                        "compile-lib:1:compile",
                        "shared:1:compile",
                        "provided-lib:1:provided",
                        "system-lib:1:system",
                        "test-lib:1:test"),
                flattened(session, dependencies, PathScope.TEST_RUNTIME));

        PathScope plusSystem = mock(PathScope.class);
        when(plusSystem.id()).thenReturn(Maven4ScopeManagerConfiguration.RS_MAIN_RUNTIME_PLUS_SYSTEM);
        when(plusSystem.dependencyScopes())
                .thenReturn(Set.of(DependencyScope.COMPILE, DependencyScope.RUNTIME, DependencyScope.SYSTEM));
        assertEquals(
                Set.of("compile-lib:1:compile", "shared:1:compile", "system-lib:1:system"),
                flattened(session, dependencies, plusSystem));

        PathScope pruning =
                Maven4ScopeManagerConfiguration.consumerPomRuntimeScope(repositorySession.getScopeManager());
        assertEquals("consumer-pom-runtime", pruning.id());
        assertEquals(PathScope.MAIN_RUNTIME.dependencyScopes(), pruning.dependencyScopes());
        assertEquals(
                Set.of("compile-lib:1:compile", "shared:2:compile", "provided-lib:1:compile"),
                flattened(session, dependencies, pruning));
        Node pruningGraph = session.collectDependencies(
                session.createDependencyCoordinates(session.createArtifactCoordinates("example:root:1")), pruning);
        assertTrue(pruningGraph.stream()
                .anyMatch(node -> "provided-lib".equals(node.dependency().artifactId())));
    }

    @Test
    void maven3PrunesWithMainRuntime() {
        var manager = new ScopeManagerImpl(Maven3ScopeManagerConfiguration.INSTANCE);
        assertTrue(manager.getResolutionScope("consumer-pom-runtime").isEmpty());
        assertSame(PathScope.MAIN_RUNTIME, Maven4ScopeManagerConfiguration.consumerPomRuntimeScope(manager));
    }

    private static Set<String> flattened(Session session, List<DependencyCoordinates> dependencies, PathScope scope) {
        var request = DependencyResolverRequest.builder()
                .requestType(DependencyResolverRequest.RequestType.FLATTEN)
                .session(session)
                .dependencies(dependencies)
                .pathScope(scope)
                .build();
        return session.getService(DependencyResolver.class).resolve(request).getNodes().stream()
                .map(Node::dependency)
                .map(d -> d.artifactId() + ":" + d.version() + ":" + d.scope().id())
                .collect(Collectors.toSet());
    }

    private void pom(String artifact, String version, String dependencies) throws Exception {
        Path dir = Files.createDirectories(
                repository.resolve("example").resolve(artifact).resolve(version));
        Files.writeString(
                dir.resolve(artifact + "-" + version + ".pom"), """
                <project><modelVersion>4.0.0</modelVersion>
                  <groupId>example</groupId><artifactId>%s</artifactId><version>%s</version>
                  <dependencies>%s</dependencies>
                </project>
                """.formatted(artifact, version, dependencies));
    }

    private static String dependency(String artifact, String version, String scope) {
        return """
                <dependency><groupId>example</groupId><artifactId>%s</artifactId>
                  <version>%s</version><scope>%s</scope></dependency>
                """.formatted(artifact, version, scope);
    }
}
