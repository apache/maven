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
package org.apache.maven.internal.impl;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

import org.apache.maven.api.Language;
import org.apache.maven.api.Packaging;
import org.apache.maven.api.ProducedArtifact;
import org.apache.maven.api.Project;
import org.apache.maven.api.ProjectScope;
import org.apache.maven.api.SourceRoot;
import org.apache.maven.api.Type;
import org.apache.maven.api.model.Source;
import org.apache.maven.api.services.ArtifactManager;
import org.apache.maven.impl.DefaultModelVersionParser;
import org.apache.maven.impl.DefaultSourceRoot;
import org.apache.maven.impl.DefaultVersionParser;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.util.version.GenericVersionScheme;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

class DefaultProjectManagerTest {

    private DefaultProjectManager projectManager;

    private Project project;

    private ProducedArtifact artifact;

    private Path artifactPath;

    @Test
    void addGeneratedSourceRoots() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        MavenProject mavenProject = new MavenProject();
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        Project project = project(session, mavenProject);
        DefaultProjectManager projectManager = new DefaultProjectManager(session, Mockito.mock(ArtifactManager.class));

        projectManager.addSourceRoot(
                project, ProjectScope.MAIN, Language.JAVA_FAMILY, Path.of("target/generated-sources/main"), true);
        projectManager.addSourceRoot(
                project, ProjectScope.TEST, Language.JAVA_FAMILY, Path.of("target/generated-test-sources/test"), true);
        projectManager.addSourceRoot(project, ProjectScope.MAIN, Language.JAVA_FAMILY, Path.of("src/main/java"));
        projectManager.addSourceRoot(
                project, ProjectScope.MAIN, Language.JAVA_FAMILY, Path.of("target/generated-sources/main"), false);

        List<SourceRoot> roots = projectManager.getSourceRoots(project).stream().toList();
        assertEquals(3, roots.size());
        assertTrue(roots.get(0).generated());
        assertTrue(roots.get(1).generated());
        assertFalse(roots.get(2).generated());
    }

    @Test
    void legacyFacadeMutationsAreVisibleThroughProjectManager() throws Exception {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        DefaultVersionParser versionParser =
                new DefaultVersionParser(new DefaultModelVersionParser(new GenericVersionScheme()));
        when(session.parseVersion("1.0")).thenReturn(versionParser.parseVersion("1.0"));
        MavenProject mavenProject = new MavenProject();
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        Project project = project(session, mavenProject);
        DefaultProjectManager projectManager = new DefaultProjectManager(session, Mockito.mock(ArtifactManager.class));
        SourceRoot sourceRoot = new DefaultSourceRoot(
                ProjectScope.MAIN, Language.JAVA_FAMILY, Path.of("target", "project", "src", "main", "java"));
        org.apache.maven.artifact.Artifact attachedArtifact = new org.apache.maven.artifact.DefaultArtifact(
                "group", "artifact", "1.0", "compile", "jar", "tests", new TestArtifactHandler("jar"));
        mavenProject.addSourceRoot(sourceRoot);
        mavenProject.addAttachedArtifact(attachedArtifact);
        mavenProject.getProperties().setProperty("key", "value");

        assertEquals(
                List.of(sourceRoot),
                projectManager.getSourceRoots(project).stream().toList());
        assertEquals(
                List.of("group:artifact:jar:tests:1.0"),
                projectManager.getAttachedArtifacts(project).stream()
                        .map(ProducedArtifact::key)
                        .toList());
        assertEquals("value", projectManager.getProperties(project).get("key"));
    }

    @Test
    void attachArtifact() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        ArtifactManager artifactManager = Mockito.mock(ArtifactManager.class);
        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("myGroup");
        mavenProject.setArtifactId("myArtifact");
        mavenProject.setVersion("1.0-SNAPSHOT");
        project = project(session, mavenProject);
        artifact = Mockito.mock(ProducedArtifact.class);
        artifactPath = Paths.get("");
        DefaultVersionParser versionParser =
                new DefaultVersionParser(new DefaultModelVersionParser(new GenericVersionScheme()));
        projectManager = new DefaultProjectManager(session, artifactManager);

        when(artifact.getGroupId()).thenReturn("myGroup");
        when(artifact.getArtifactId()).thenReturn("myArtifact");
        when(artifact.getBaseVersion()).thenReturn(versionParser.parseVersion("1.0-SNAPSHOT"));
        when(session.toArtifact(artifact))
                .thenReturn(new org.eclipse.aether.artifact.DefaultArtifact(
                        "myGroup", "myArtifact", "", "jar", "1.0-SNAPSHOT"));
        projectManager.attachArtifact(project, artifact, artifactPath);

        // Verify that an exception is thrown when the artifactId differs
        when(artifact.getArtifactId()).thenReturn("anotherArtifact");
        assertExceptionMessageContains("myGroup:myArtifact:1.0-SNAPSHOT", "myGroup:anotherArtifact:1.0-SNAPSHOT");

        // Add a Java module. It should relax the restriction on artifactId.
        projectManager.addSourceRoot(
                project,
                new DefaultSourceRoot(
                        ProjectScope.MAIN,
                        Language.JAVA_FAMILY,
                        "org.foo.bar",
                        null,
                        Path.of("myProject"),
                        null,
                        null,
                        false,
                        null,
                        true));

        // Verify that we get the same exception when the artifactId does not match the module name
        assertExceptionMessageContains("", "anotherArtifact");

        // Verify that no exception is thrown when the artifactId is the module name
        when(artifact.getArtifactId()).thenReturn("org.foo.bar");
        projectManager.attachArtifact(project, artifact, artifactPath);

        // Verify that an exception is thrown when the groupId differs
        when(artifact.getGroupId()).thenReturn("anotherGroup");
        assertExceptionMessageContains("myGroup:myArtifact:1.0-SNAPSHOT", "anotherGroup:org.foo.bar:1.0-SNAPSHOT");
    }

    @Test
    void ordinaryJarPackagingProducesMainArtifact() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        Packaging packaging = Mockito.mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(true);
        when(session.requirePackaging("jar")).thenReturn(packaging);

        ProducedArtifact pomProduced = Mockito.mock(ProducedArtifact.class);
        ProducedArtifact jarProduced = Mockito.mock(ProducedArtifact.class);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "pom".equals(a.getExtension()))))
                .thenReturn(pomProduced);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "jar".equals(a.getExtension()))))
                .thenReturn(jarProduced);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("org.foo");
        mavenProject.setArtifactId("bar");
        mavenProject.setVersion("1.0.0");
        mavenProject.setPackaging("jar");
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        mavenProject.setArtifact(new org.apache.maven.artifact.DefaultArtifact(
                "org.foo", "bar", "1.0.0", "compile", "jar", "", new TestArtifactHandler("jar")));

        Project project = project(session, mavenProject);
        assertTrue(project.packaging().producesMainArtifact());
        assertTrue(project.producesMainArtifact());
        assertSame(project.packaging(), project.packaging());

        List<ProducedArtifact> artifacts = project.getArtifacts();
        assertEquals(2, artifacts.size());
        assertTrue(artifacts.contains(pomProduced));
        assertTrue(artifacts.contains(jarProduced));
        assertTrue(project.mainArtifact().isPresent());

        DefaultProjectManager projectManager = new DefaultProjectManager(session, Mockito.mock(ArtifactManager.class));
        Collection<ProducedArtifact> all = projectManager.getAllArtifacts(project);
        assertEquals(2, all.size());
    }

    @Test
    void jarPackagingProducesMainArtifactBeforeLegacyArtifactIsInitialized() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        Packaging packaging = Mockito.mock(Packaging.class);
        Type type = Mockito.mock(Type.class);
        when(packaging.producesMainArtifact()).thenReturn(true);
        when(packaging.type()).thenReturn(type);
        when(type.extension()).thenReturn("jar");
        when(session.requirePackaging("jar")).thenReturn(packaging);

        ProducedArtifact pomProduced = Mockito.mock(ProducedArtifact.class);
        ProducedArtifact jarProduced = Mockito.mock(ProducedArtifact.class);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "pom".equals(a.getExtension()))))
                .thenReturn(pomProduced);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "jar".equals(a.getExtension()))))
                .thenReturn(jarProduced);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("org.foo");
        mavenProject.setArtifactId("bar");
        mavenProject.setVersion("1.0.0");
        mavenProject.setPackaging("jar");
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());

        Project project = project(session, mavenProject);

        assertTrue(project.producesMainArtifact());
        assertEquals(List.of(pomProduced, jarProduced), project.getArtifacts());
        assertSame(jarProduced, project.mainArtifact().orElseThrow());
    }

    @Test
    void pomPackagingDoesNotProduceMainArtifact() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        Packaging packaging = Mockito.mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(false);
        when(session.requirePackaging("pom")).thenReturn(packaging);

        ProducedArtifact pomProduced = Mockito.mock(ProducedArtifact.class);
        when(session.getArtifact(Mockito.eq(ProducedArtifact.class), Mockito.any()))
                .thenReturn(pomProduced);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("org.foo");
        mavenProject.setArtifactId("bar-parent");
        mavenProject.setVersion("1.0.0");
        mavenProject.setPackaging("pom");
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        mavenProject.setArtifact(new org.apache.maven.artifact.DefaultArtifact(
                "org.foo", "bar-parent", "1.0.0", "compile", "pom", "", new TestArtifactHandler("pom")));

        Project project = project(session, mavenProject);
        assertFalse(project.packaging().producesMainArtifact());
        assertFalse(project.producesMainArtifact());
        assertSame(project.packaging(), project.packaging());

        List<ProducedArtifact> artifacts = project.getArtifacts();
        assertEquals(1, artifacts.size());
        assertTrue(artifacts.contains(pomProduced));
        assertFalse(project.mainArtifact().isPresent());
    }

    @Test
    void bomPackagingDoesNotProduceMainArtifact() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        Packaging packaging = Mockito.mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(false);
        when(session.requirePackaging("bom")).thenReturn(packaging);

        ProducedArtifact pomProduced = Mockito.mock(ProducedArtifact.class);
        when(session.getArtifact(Mockito.eq(ProducedArtifact.class), Mockito.any()))
                .thenReturn(pomProduced);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("org.foo");
        mavenProject.setArtifactId("bar-bom");
        mavenProject.setVersion("1.0.0");
        mavenProject.setPackaging("bom");
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        mavenProject.setArtifact(new org.apache.maven.artifact.DefaultArtifact(
                "org.foo", "bar-bom", "1.0.0", "compile", "pom", "", new TestArtifactHandler("pom")));

        Project project = project(session, mavenProject);
        assertFalse(project.packaging().producesMainArtifact());
        assertFalse(project.producesMainArtifact());
        assertSame(project.packaging(), project.packaging());

        List<ProducedArtifact> artifacts = project.getArtifacts();
        assertEquals(1, artifacts.size());
        assertTrue(artifacts.contains(pomProduced));
        assertFalse(project.mainArtifact().isPresent());
    }

    @Test
    void staticModuleSourceHierarchyDoesNotProduceMainArtifact() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        Packaging packaging = Mockito.mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(true);
        when(session.requirePackaging("jar")).thenReturn(packaging);

        ProducedArtifact pomProduced = Mockito.mock(ProducedArtifact.class);
        ProducedArtifact jarProduced = Mockito.mock(ProducedArtifact.class);

        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "pom".equals(a.getExtension()))))
                .thenReturn(pomProduced);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a ->
                                a != null && "jar".equals(a.getExtension()) && "myArtifact".equals(a.getArtifactId()))))
                .thenReturn(jarProduced);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("myGroup");
        mavenProject.setArtifactId("myArtifact");
        mavenProject.setVersion("1.0-SNAPSHOT");
        mavenProject.setPackaging("jar");
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        mavenProject.setArtifact(new org.apache.maven.artifact.DefaultArtifact(
                "myGroup", "myArtifact", "1.0-SNAPSHOT", "compile", "jar", "", new TestArtifactHandler("jar")));

        Source source = Source.newBuilder().module("org.foo.bar").build();
        org.apache.maven.api.model.Build modelBuild = org.apache.maven.api.model.Build.newBuilder()
                .sources(List.of(source))
                .build();
        mavenProject.setBuild(new org.apache.maven.model.Build(modelBuild));

        Project project = project(session, mavenProject);

        assertTrue(project.packaging().producesMainArtifact());
        assertFalse(project.producesMainArtifact());
        assertSame(project.packaging(), project.packaging());

        List<ProducedArtifact> artifacts = project.getArtifacts();
        assertEquals(1, artifacts.size());
        assertTrue(artifacts.contains(pomProduced));
        assertFalse(artifacts.contains(jarProduced));
        assertFalse(project.mainArtifact().isPresent());

        DefaultProjectManager projectManager = new DefaultProjectManager(session, Mockito.mock(ArtifactManager.class));
        Collection<ProducedArtifact> all = projectManager.getAllArtifacts(project);
        assertEquals(1, all.size());
        assertTrue(all.contains(pomProduced));
        assertFalse(all.contains(jarProduced));
    }

    @Test
    void moduleSourceHierarchyDoesNotProduceMainArtifactAndAttachesModuleJars() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        Packaging packaging = Mockito.mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(true);
        when(session.requirePackaging("jar")).thenReturn(packaging);

        DefaultVersionParser versionParser =
                new DefaultVersionParser(new DefaultModelVersionParser(new GenericVersionScheme()));
        when(session.parseVersion("1.0-SNAPSHOT")).thenReturn(versionParser.parseVersion("1.0-SNAPSHOT"));

        ProducedArtifact pomProduced = Mockito.mock(ProducedArtifact.class);
        ProducedArtifact jarProduced = Mockito.mock(ProducedArtifact.class);
        ProducedArtifact moduleJarProduced = Mockito.mock(ProducedArtifact.class);

        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "pom".equals(a.getExtension()))))
                .thenReturn(pomProduced);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a ->
                                a != null && "jar".equals(a.getExtension()) && "myArtifact".equals(a.getArtifactId()))))
                .thenReturn(jarProduced);
        when(session.getArtifact(
                        Mockito.eq(ProducedArtifact.class),
                        Mockito.argThat(a -> a != null && "org.foo.bar".equals(a.getArtifactId()))))
                .thenReturn(moduleJarProduced);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("myGroup");
        mavenProject.setArtifactId("myArtifact");
        mavenProject.setVersion("1.0-SNAPSHOT");
        mavenProject.setPackaging("jar");
        mavenProject.setFile(
                Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());
        org.apache.maven.artifact.Artifact legacyArtifact = new org.apache.maven.artifact.DefaultArtifact(
                "myGroup", "myArtifact", "1.0-SNAPSHOT", "compile", "jar", "", new TestArtifactHandler("jar"));
        mavenProject.setArtifact(legacyArtifact);

        Project project = project(session, mavenProject);
        ArtifactManager artifactManager = Mockito.mock(ArtifactManager.class);
        DefaultProjectManager projectManager = new DefaultProjectManager(session, artifactManager);

        // Before adding module source root: standard JAR produces main artifact
        assertTrue(project.packaging().producesMainArtifact());
        assertTrue(project.producesMainArtifact());
        assertSame(project.packaging(), project.packaging());
        assertEquals(2, project.getArtifacts().size());

        // Add module source root
        projectManager.addSourceRoot(
                project,
                new DefaultSourceRoot(
                        ProjectScope.MAIN,
                        Language.JAVA_FAMILY,
                        "org.foo.bar",
                        null,
                        Path.of("myProject"),
                        null,
                        null,
                        false,
                        null,
                        true));

        // The immutable project is stable while the holder owns the new build-time state.
        assertSame(project, mavenProject.getMutableProject().project());
        assertTrue(project.producesMainArtifact());
        assertEquals(1, projectManager.getSourceRoots(project).size());
        assertTrue(projectManager.getPath(project).isEmpty());

        // Legacy MavenProject.getArtifact() remains intact for backward compatibility
        assertEquals(legacyArtifact, mavenProject.getArtifact());

        // Attach module JAR
        ProducedArtifact attachedModuleJar = Mockito.mock(ProducedArtifact.class);
        when(attachedModuleJar.getGroupId()).thenReturn("myGroup");
        when(attachedModuleJar.getArtifactId()).thenReturn("org.foo.bar");
        when(attachedModuleJar.getBaseVersion()).thenReturn(versionParser.parseVersion("1.0-SNAPSHOT"));
        when(attachedModuleJar.getExtension()).thenReturn("jar");
        when(attachedModuleJar.getClassifier()).thenReturn("");
        when(session.toArtifact(attachedModuleJar))
                .thenReturn(new org.eclipse.aether.artifact.DefaultArtifact(
                        "myGroup", "org.foo.bar", "", "jar", "1.0-SNAPSHOT"));
        projectManager.attachArtifact(project, attachedModuleJar, Path.of("target/org.foo.bar-1.0-SNAPSHOT.jar"));

        // All artifacts includes POM and attached module JAR, without the directory main artifact
        Collection<ProducedArtifact> allArtifacts = projectManager.getAllArtifacts(project);
        assertEquals(2, allArtifacts.size());
        assertTrue(allArtifacts.contains(pomProduced));
        assertTrue(allArtifacts.contains(attachedModuleJar));
        assertFalse(allArtifacts.contains(jarProduced));
    }

    @Test
    void attachedArtifactPathPreservedOnLegacyView() {
        InternalMavenSession session = Mockito.mock(InternalMavenSession.class);
        DefaultVersionParser versionParser =
                new DefaultVersionParser(new DefaultModelVersionParser(new GenericVersionScheme()));
        when(session.parseVersion(Mockito.anyString()))
                .thenAnswer(inv -> versionParser.parseVersion(inv.getArgument(0)));
        Packaging packaging = Mockito.mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(false);
        when(session.requirePackaging(Mockito.anyString())).thenReturn(packaging);
        when(session.getProject((MavenProject) null)).thenReturn(null);
        org.apache.maven.execution.MavenSession mavenSession =
                Mockito.mock(org.apache.maven.execution.MavenSession.class);
        when(session.getMavenSession()).thenReturn(mavenSession);

        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId("g");
        mavenProject.setArtifactId("a");
        mavenProject.setVersion("1");
        mavenProject.setFile(Path.of("target", "pom.xml").toAbsolutePath().toFile());
        Project project = project(session, mavenProject);

        // Set up real ArtifactManager so paths are tracked
        ArtifactManager artifactManager = new DefaultArtifactManager(session);
        // Wire session.toArtifact to look up path from ArtifactManager (like the real impl)
        when(session.getArtifact(Mockito.eq(ProducedArtifact.class), Mockito.any()))
                .thenAnswer(inv -> new org.apache.maven.impl.DefaultProducedArtifact(session, inv.getArgument(1)));
        // session.toArtifact resolves path from ArtifactManager (mirrors real AbstractSession)
        when(session.toArtifact(Mockito.any(org.apache.maven.api.Artifact.class)))
                .thenAnswer(inv -> {
                    org.apache.maven.api.Artifact a = inv.getArgument(0);
                    Path p = artifactManager.getPath(a).orElse(null);
                    if (a instanceof org.apache.maven.impl.DefaultArtifact da) {
                        org.eclipse.aether.artifact.Artifact ea = da.getArtifact();
                        return java.util.Objects.equals(p, ea.getPath())
                                ? ea
                                : new org.eclipse.aether.artifact.DefaultArtifact(
                                        ea.getGroupId(),
                                        ea.getArtifactId(),
                                        ea.getClassifier(),
                                        ea.getExtension(),
                                        ea.getVersion(),
                                        null,
                                        p);
                    }
                    return new org.eclipse.aether.artifact.DefaultArtifact(
                            a.getGroupId(),
                            a.getArtifactId(),
                            a.classifier(),
                            a.extension(),
                            a.version().toString(),
                            null,
                            p);
                });

        // Attach a v4 artifact with a path
        Path jarPath = Path.of("target", "a-1.jar").toAbsolutePath();
        ProducedArtifact v4Artifact = Mockito.mock(ProducedArtifact.class);
        when(v4Artifact.groupId()).thenReturn("g");
        when(v4Artifact.getGroupId()).thenReturn("g");
        when(v4Artifact.artifactId()).thenReturn("a");
        when(v4Artifact.getArtifactId()).thenReturn("a");
        when(v4Artifact.version()).thenReturn(versionParser.parseVersion("1"));
        when(v4Artifact.baseVersion()).thenReturn(versionParser.parseVersion("1"));
        when(v4Artifact.getBaseVersion()).thenReturn(versionParser.parseVersion("1"));
        when(v4Artifact.extension()).thenReturn("jar");
        when(v4Artifact.getExtension()).thenReturn("jar");
        when(v4Artifact.classifier()).thenReturn("");
        when(v4Artifact.getClassifier()).thenReturn("");
        when(v4Artifact.key()).thenReturn("g:a:jar:1");

        DefaultProjectManager projectManager = new DefaultProjectManager(session, artifactManager);
        projectManager.attachArtifact(project, v4Artifact, jarPath);

        // The legacy view must expose the file set by setPath
        java.util.List<org.apache.maven.artifact.Artifact> attached = mavenProject.getAttachedArtifacts();
        assertEquals(1, attached.size());
        assertEquals(jarPath.toFile(), attached.get(0).getFile());
    }

    /**
     * Verifies that {@code projectManager.attachArtifact(…)} throws an exception,
     * and that the exception message contains the expected and actual <abbr>GAV</abbr>.
     *
     * @param expectedGAV the expected <abbr>GAV</abbr> that the exception message should contain
     * @param actualGAV the actual <abbr>GAV</abbr> that the exception message should contain
     */
    private void assertExceptionMessageContains(String expectedGAV, String actualGAV) {
        String cause = assertThrows(
                        IllegalArgumentException.class,
                        () -> projectManager.attachArtifact(project, artifact, artifactPath))
                .getMessage();
        Supplier<String> message = () ->
                String.format("The exception message does not contain the expected GAV. Message was:%n%s%n", cause);

        assertTrue(cause.contains(expectedGAV), message);
        assertTrue(cause.contains(actualGAV), message);
    }

    private static Project project(InternalMavenSession session, MavenProject mavenProject) {
        DefaultProject project = LegacyProjectAdapter.snapshot(session, mavenProject);
        mavenProject.getMutableProject().initialize(project);
        when(session.getMavenProject(Mockito.any(Project.class))).thenReturn(mavenProject);
        when(session.getMutableProject(Mockito.any(Project.class))).thenReturn(mavenProject.getMutableProject());
        return project;
    }
}
