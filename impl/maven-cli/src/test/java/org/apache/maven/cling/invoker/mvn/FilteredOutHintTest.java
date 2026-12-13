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
package org.apache.maven.cling.invoker.mvn;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.maven.api.logging.LogEvent;
import org.apache.maven.api.logging.LogLevel;
import org.apache.maven.api.logging.LogSink;
import org.apache.maven.api.logging.Logger;
import org.apache.maven.api.logging.LoggerManager;
import org.apache.maven.api.services.Lookup;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenExecutionResult;
import org.apache.maven.logging.impl.DefaultLoggerManager;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.transfer.ArtifactFilteredOutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Unit tests for {@link MavenInvoker#logFilteredOutHint(MavenContext, Throwable, MavenExecutionResult, java.util.Set)}.
 */
class FilteredOutHintTest {

    /** Accumulated ERROR-level messages captured via the LogSink. */
    private final List<String> errorLog = new ArrayList<>();

    @BeforeEach
    void setUp() {
        DefaultLoggerManager manager = new DefaultLoggerManager();
        manager.setLogSink(new LogSink() {
            @Override
            public void accept(LogEvent event) {
                if (event.level() == LogLevel.ERROR && event.message() != null) {
                    errorLog.add(event.message());
                }
            }
        });
        LoggerManager.set(manager);
    }

    @AfterEach
    void tearDown() {
        LoggerManager.set(null);
        errorLog.clear();
    }

    private MavenContext makeContext() {
        MavenContext context = mock(MavenContext.class);
        context.logger = Logger.of(MavenInvoker.class);
        return context;
    }

    /** Subclass that exposes the protected method without requiring a real Lookup. */
    static class TestableInvoker extends MavenInvoker {
        TestableInvoker() {
            super(mock(Lookup.class), null);
        }
    }

    private ArtifactResolutionException makeException(String groupId, String artifactId, String version) {
        RemoteRepository repo =
                new RemoteRepository.Builder("central", "default", "https://repo.maven.apache.org/maven2").build();
        ArtifactFilteredOutException filterEx = new ArtifactFilteredOutException(
                new DefaultArtifact(groupId + ":" + artifactId + ":jar:" + version), repo, "Prefix NOT allowed");
        ArtifactResult result = new ArtifactResult(new ArtifactRequest(
                new DefaultArtifact(groupId + ":" + artifactId + ":jar:" + version), List.of(repo), null));
        result.addException(filterEx);
        return new ArtifactResolutionException(List.of(result), "Could not resolve artifact");
    }

    private MavenProject makeProject(String groupId, String artifactId, String version) {
        MavenProject project = new MavenProject();
        project.setGroupId(groupId);
        project.setArtifactId(artifactId);
        project.setVersion(version);
        return project;
    }

    @Test
    void noHintWhenNoFilteredException() {
        MavenExecutionResult result = new DefaultMavenExecutionResult();
        new TestableInvoker()
                .logFilteredOutHint(makeContext(), new RuntimeException("unrelated"), result, new HashSet<>());
        assertTrue(errorLog.isEmpty(), "No hint should be logged for unrelated exceptions");
    }

    @Test
    void hintForUnselectedReactorProject() {
        // lib is in all-projects but NOT in selected projects
        MavenProject lib = makeProject("com.example", "lib", "1.0-SNAPSHOT");
        MavenProject app = makeProject("com.example", "app", "1.0-SNAPSHOT");

        MavenExecutionResult result = new DefaultMavenExecutionResult();
        result.setAllProjects(List.of(lib, app));
        result.setTopologicallySortedProjects(List.of(app)); // only app selected via -pl

        ArtifactResolutionException exception = makeException("com.example", "lib", "1.0-SNAPSHOT");

        new TestableInvoker().logFilteredOutHint(makeContext(), exception, result, new HashSet<>());

        String combined = String.join(" ", errorLog);
        assertTrue(combined.contains("com.example:lib:1.0-SNAPSHOT"), "Should name the artifact");
        assertTrue(combined.contains("was not selected"), "Should indicate the project was not selected");
        assertTrue(combined.contains("-am"), "Should suggest -am");
    }

    @Test
    void hintForSelectedButUnbuiltReactorProject() {
        // lib is in both all-projects AND selected projects (but filtered out — ordering issue)
        MavenProject lib = makeProject("com.example", "lib", "1.0-SNAPSHOT");
        MavenProject app = makeProject("com.example", "app", "1.0-SNAPSHOT");

        MavenExecutionResult result = new DefaultMavenExecutionResult();
        result.setAllProjects(List.of(lib, app));
        result.setTopologicallySortedProjects(List.of(lib, app)); // both selected

        ArtifactResolutionException exception = makeException("com.example", "lib", "1.0-SNAPSHOT");

        new TestableInvoker().logFilteredOutHint(makeContext(), exception, result, new HashSet<>());

        String combined = String.join(" ", errorLog);
        assertTrue(combined.contains("com.example:lib:1.0-SNAPSHOT"), "Should name the artifact");
        assertTrue(combined.contains("has not been built yet"), "Should indicate not yet built");
    }

    @Test
    void noHintForExternalArtifact() {
        // External artifacts are handled by DefaultExceptionHandler — MavenInvoker should stay silent
        MavenProject app = makeProject("com.example", "app", "1.0-SNAPSHOT");

        MavenExecutionResult result = new DefaultMavenExecutionResult();
        result.setAllProjects(List.of(app));
        result.setTopologicallySortedProjects(List.of(app));

        ArtifactResolutionException exception = makeException("org.external", "library", "2.0");

        new TestableInvoker().logFilteredOutHint(makeContext(), exception, result, new HashSet<>());

        assertTrue(
                errorLog.isEmpty(),
                "MavenInvoker should not duplicate the DefaultExceptionHandler hint for external artifacts");
    }

    @Test
    void noHintForExternalArtifactWithEmptyReactor() {
        // No reactor at all — external artifact, DefaultExceptionHandler already covers it
        MavenExecutionResult result = new DefaultMavenExecutionResult();

        ArtifactResolutionException exception = makeException("org.external", "library", "2.0");

        new TestableInvoker().logFilteredOutHint(makeContext(), exception, result, new HashSet<>());

        assertTrue(errorLog.isEmpty(), "MavenInvoker should not log anything for external artifacts with no reactor");
    }

    @Test
    void deduplicationPreventsDoubleHint() {
        // Same artifact filtered out twice — should only log once
        MavenProject lib = makeProject("com.example", "lib", "1.0-SNAPSHOT");
        MavenProject app = makeProject("com.example", "app", "1.0-SNAPSHOT");

        MavenExecutionResult result = new DefaultMavenExecutionResult();
        result.setAllProjects(List.of(lib, app));
        result.setTopologicallySortedProjects(List.of(app)); // lib not selected

        ArtifactResolutionException exception = makeException("com.example", "lib", "1.0-SNAPSHOT");

        Set<String> alreadyHinted = new HashSet<>();
        TestableInvoker invoker = new TestableInvoker();
        MavenContext context = makeContext();
        invoker.logFilteredOutHint(context, exception, result, alreadyHinted);
        int countAfterFirst = errorLog.size();
        invoker.logFilteredOutHint(context, exception, result, alreadyHinted);

        assertTrue(countAfterFirst > 0, "Should log on first call");
        assertTrue(errorLog.size() == countAfterFirst, "Should not log again for the same artifact");
    }
}
