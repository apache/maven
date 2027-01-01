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
package org.apache.maven.project;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.api.Language;
import org.apache.maven.api.Packaging;
import org.apache.maven.api.ProjectScope;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.impl.DefaultModelVersionParser;
import org.apache.maven.impl.DefaultSourceRoot;
import org.apache.maven.impl.DefaultVersionParser;
import org.apache.maven.internal.impl.InternalMavenSession;
import org.apache.maven.internal.impl.LegacyProjectAdapter;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Profile;
import org.eclipse.aether.util.version.GenericVersionScheme;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MavenProjectTest extends AbstractMavenProjectTestCase {

    @Test
    void testShouldInterpretChildPathAdjustmentBasedOnModulePaths() throws IOException {
        Model parentModel = new Model();
        parentModel.addModule("../child");

        MavenProject parentProject = new MavenProject(parentModel);

        Model childModel = new Model();
        childModel.setArtifactId("artifact");

        MavenProject childProject = new MavenProject(childModel);

        File childFile = new File(
                System.getProperty("java.io.tmpdir"),
                "maven-project-tests" + System.currentTimeMillis() + "/child/pom.xml");

        childProject.setFile(childFile);

        String adjustment = parentProject.getModulePathAdjustment(childProject);

        assertNotNull(adjustment);

        assertEquals("..", adjustment);
    }

    @Test
    void testIdentityProtoInheritance() {
        Parent parent = new Parent();

        parent.setGroupId("test-group");
        parent.setVersion("1000");
        parent.setArtifactId("test-artifact");

        Model model = new Model();

        model.setParent(parent);
        model.setArtifactId("real-artifact");

        MavenProject project = new MavenProject(model);

        assertEquals("test-group", project.getGroupId(), "groupId proto-inheritance failed.");
        assertEquals("real-artifact", project.getArtifactId(), "artifactId is masked.");
        assertEquals("1000", project.getVersion(), "version proto-inheritance failed.");

        // draw the NPE.
        project.getId();
    }

    @Test
    void testEmptyConstructor() {
        MavenProject project = new MavenProject();

        assertEquals(
                MavenProject.EMPTY_PROJECT_GROUP_ID + ":" + MavenProject.EMPTY_PROJECT_ARTIFACT_ID + ":jar:"
                        + MavenProject.EMPTY_PROJECT_VERSION,
                project.getId());
    }

    @Test
    void detachedProjectExposesLiveModelAndProperties() {
        MavenProject project = new MavenProject();

        project.setGroupId("group");
        project.setArtifactId("artifact");
        project.getProperties().setProperty("key", "value");
        project.getModel().setVersion("1.0");

        assertEquals("group:artifact:jar:1.0", project.getId());
        assertEquals("value", project.getModel().getProperties().getProperty("key"));
    }

    @Test
    void copyAndClonePreserveCurrentRelationshipSemantics() {
        MavenProject parent = new MavenProject();
        MavenProject executionProject = new MavenProject();
        MavenProject project = new MavenProject();
        project.setParent(parent);
        project.setExecutionProject(executionProject);

        MavenProject copy = new MavenProject(project);
        MavenProject clone = project.clone();

        assertNull(copy.getParent());
        assertSame(copy, copy.getExecutionProject());
        assertSame(parent, clone.getParent());
        assertSame(executionProject, clone.getExecutionProject());
    }

    @Test
    void sameGavProjectsKeepIndependentMutableStateAndOrdering() {
        MavenProject first = project("group", "artifact", "1.0");
        MavenProject second = project("group", "artifact", "1.0");
        first.setFile(Path.of("target", "first", "pom.xml").toAbsolutePath().toFile());
        second.setFile(Path.of("target", "second", "pom.xml").toAbsolutePath().toFile());

        first.getProperties().setProperty("owner", "first");
        first.addCompileSourceRoot("src/first");
        first.addCompileSourceRoot("src/second");
        org.apache.maven.artifact.handler.ArtifactHandler jarHandler =
                new org.apache.maven.artifact.handler.DefaultArtifactHandler("jar");
        Artifact firstArtifact = new DefaultArtifact("group", "artifact", "1.0", "compile", "jar", "one", jarHandler);
        Artifact secondArtifact = new DefaultArtifact("group", "artifact", "1.0", "compile", "jar", "two", jarHandler);
        first.addAttachedArtifact(firstArtifact);
        first.addAttachedArtifact(secondArtifact);

        assertNotSame(first, second);
        assertNull(second.getProperties().getProperty("owner"));
        assertTrue(second.getSourceRoots().isEmpty());
        assertTrue(second.getAttachedArtifacts().isEmpty());
        assertEquals(List.of(firstArtifact, secondArtifact), first.getAttachedArtifacts());
        assertTrue(Path.of(first.getCompileSourceRoots().get(0)).endsWith(Path.of("src", "first")));
        assertTrue(Path.of(first.getCompileSourceRoots().get(1)).endsWith(Path.of("src", "second")));
    }

    @Test
    void testClone() throws Exception {
        File f = getFileForClasspathResource("canonical-pom.xml");
        MavenProject projectToClone = getProject(f);

        MavenProject clonedProject = projectToClone.clone();
        assertEquals("maven-core", clonedProject.getArtifactId());
        Map<?, ?> clonedMap = clonedProject.getManagedVersionMap();
        assertNotNull(clonedMap, "ManagedVersionMap not copied");
        assertTrue(clonedMap.isEmpty(), "ManagedVersionMap is not empty");
    }

    @Test
    void testCloneWithDependencyManagement() throws Exception {
        File f = getFileForClasspathResource("dependencyManagement-pom.xml");
        MavenProject projectToClone = getProjectWithDependencies(f);
        DependencyManagement dep = projectToClone.getDependencyManagement();
        assertNotNull(dep, "No dependencyManagement");
        List<?> list = dep.getDependencies();
        assertNotNull(list, "No dependencies");
        assertTrue(!list.isEmpty(), "Empty dependency list");

        Map<?, ?> map = projectToClone.getManagedVersionMap();
        assertNotNull(map, "No ManagedVersionMap");
        assertTrue(!map.isEmpty(), "ManagedVersionMap is empty");

        MavenProject clonedProject = projectToClone.clone();
        assertEquals("maven-core", clonedProject.getArtifactId());
        Map<?, ?> clonedMap = clonedProject.getManagedVersionMap();
        assertNotNull(clonedMap, "ManagedVersionMap not copied");
        assertTrue(!clonedMap.isEmpty(), "ManagedVersionMap is empty");
        assertTrue(clonedMap.containsKey("maven-test:maven-test-b:jar"), "ManagedVersionMap does not contain test key");
    }

    @Test
    void testGetModulePathAdjustment() throws IOException {
        Model moduleModel = new Model();

        MavenProject module = new MavenProject(moduleModel);
        module.setFile(new File("module-dir/pom.xml"));

        Model parentModel = new Model();
        parentModel.addModule("../module-dir");

        MavenProject parent = new MavenProject(parentModel);
        parent.setFile(new File("parent-dir/pom.xml"));

        String pathAdjustment = parent.getModulePathAdjustment(module);

        assertEquals("..", pathAdjustment);
    }

    @Test
    void testCloneWithDistributionManagement() throws Exception {

        File f = getFileForClasspathResource("distributionManagement-pom.xml");
        MavenProject projectToClone = getProject(f);

        MavenProject clonedProject = projectToClone.clone();
        assertNotNull(
                clonedProject.getDistributionManagementArtifactRepository(), "clonedProject - distributionManagement");
    }

    @Test
    void testCloneWithActiveProfile() throws Exception {

        File f = getFileForClasspathResource("withActiveByDefaultProfile-pom.xml");
        MavenProject projectToClone = getProject(f);
        List<Profile> activeProfilesOrig = projectToClone.getActiveProfiles();

        assertEquals(1, activeProfilesOrig.size(), "Expecting 1 active profile");

        MavenProject clonedProject = projectToClone.clone();

        List<Profile> activeProfilesClone = clonedProject.getActiveProfiles();

        assertEquals(1, activeProfilesClone.size(), "Expecting 1 active profile");

        assertNotSame(
                activeProfilesOrig,
                activeProfilesClone,
                "The list of active profiles should have been cloned too but is same");
    }

    @Test
    void testCloneWithBaseDir() throws Exception {
        File f = getFileForClasspathResource("canonical-pom.xml");
        MavenProject projectToClone = getProject(f);
        projectToClone.setPomFile(new File(new File(f.getParentFile(), "target"), "flattened.xml"));
        MavenProject clonedProject = projectToClone.clone();
        assertEquals(projectToClone.getFile(), clonedProject.getFile(), "POM file is preserved across clone");
        assertEquals(
                projectToClone.getBasedir(), clonedProject.getBasedir(), "Base directory is preserved across clone");
    }

    @Test
    void testUndefinedOutputDirectory() throws Exception {
        MavenProject p = new MavenProject();
        assertNoNulls(p.getCompileClasspathElements());
        assertNoNulls(p.getSystemClasspathElements());
        assertNoNulls(p.getRuntimeClasspathElements());
        assertNoNulls(p.getTestClasspathElements());
    }

    @Test
    void testAddDotFile() {
        MavenProject project = new MavenProject();

        File basedir = new File(System.getProperty("java.io.tmpdir"));
        project.setFile(new File(basedir, "file"));

        project.addCompileSourceRoot(basedir.getAbsolutePath());
        project.addCompileSourceRoot(".");

        assertEquals(1, project.getCompileSourceRoots().size());
        assertTrue(project.getSourceRoots().stream().noneMatch(source -> source.generated()));
    }

    @Test
    void testLegacySourceRootsAreNotGenerated() {
        MavenProject project = new MavenProject();
        project.setFile(Path.of("target", "project", "pom.xml").toAbsolutePath().toFile());

        project.addCompileSourceRoot("target/generated-sources/main");
        project.addTestCompileSourceRoot("target/generated-test-sources/test");

        assertEquals(2, project.getSourceRoots().size());
        assertTrue(project.getSourceRoots().stream().noneMatch(source -> source.generated()));
    }

    @Test
    void testRemoveSourceRoot() {
        MavenProject project = new MavenProject();

        File basedir = new File(System.getProperty("java.io.tmpdir"));
        project.setFile(new File(basedir, "file"));

        assertEquals(0, project.getSourceRoots().size());

        project.addSourceRoot(new DefaultSourceRoot(
                ProjectScope.MAIN, Language.JAVA_FAMILY, Path.of(basedir.getAbsolutePath(), "src/main/java")));

        assertEquals(1, project.getSourceRoots().size());

        // Try to remove a different directory
        project.removeSourceRoot(ProjectScope.MAIN, Language.JAVA_FAMILY, "src/test/java");

        assertEquals(1, project.getSourceRoots().size());

        // Try to remove a different scope
        project.removeSourceRoot(ProjectScope.TEST, Language.JAVA_FAMILY, "src/main/java");

        assertEquals(1, project.getSourceRoots().size());

        // Remove previously added root
        project.removeSourceRoot(ProjectScope.MAIN, Language.JAVA_FAMILY, "src/main/java");

        assertEquals(0, project.getSourceRoots().size());
    }

    @Test
    void pluginManagementShouldReturnNotNull() {
        MavenProject project = new MavenProject();
        assertNotNull(project.getPluginManagement());
    }

    /**
     * Two artifacts with the same groupId and artifactId but different classifiers collide in
     * {@link MavenProject#getArtifactMap()}, so only one of them is reachable (MNG-5552).
     * {@link MavenProject#getArtifactMapByDependencyConflictId()} keeps both.
     */
    @Test
    void getArtifactMapByDependencyConflictIdKeepsBothClassifiers() {
        Artifact jar = new DefaultArtifact("group", "artifact", "1.0", "compile", "jar", "", null);
        Artifact testsJar = new DefaultArtifact("group", "artifact", "1.0", "test", "jar", "tests", null);

        MavenProject project = new MavenProject();
        project.setArtifacts(Set.of(jar, testsJar));

        assertEquals(1, project.getArtifactMap().size());

        Map<String, Artifact> byConflictId = project.getArtifactMapByDependencyConflictId();
        assertEquals(2, byConflictId.size());
        assertEquals(jar, byConflictId.get("group:artifact:jar"));
        assertEquals(testsJar, byConflictId.get("group:artifact:jar:tests"));
    }

    private void assertNoNulls(List<String> elements) {
        assertFalse(elements.contains(null), "Expected " + elements + " to not contain " + null);
    }

    private static MavenProject project(String groupId, String artifactId, String version) {
        MavenProject mavenProject = new MavenProject();
        mavenProject.setGroupId(groupId);
        mavenProject.setArtifactId(artifactId);
        mavenProject.setVersion(version);
        mavenProject.setFile(
                Path.of("target", artifactId, "pom.xml").toAbsolutePath().toFile());

        // Set up a mock session so that addAttachedArtifact/getAttachedArtifacts can convert v3↔v4
        InternalMavenSession session = mock(InternalMavenSession.class);
        DefaultVersionParser versionParser =
                new DefaultVersionParser(new DefaultModelVersionParser(new GenericVersionScheme()));
        when(session.parseVersion(anyString())).thenAnswer(inv -> versionParser.parseVersion(inv.getArgument(0)));
        Packaging packaging = mock(Packaging.class);
        when(packaging.producesMainArtifact()).thenReturn(false);
        when(session.requirePackaging(anyString())).thenReturn(packaging);
        when(session.getProject((MavenProject) null)).thenReturn(null);
        when(session.getArtifact(eq(org.apache.maven.api.ProducedArtifact.class), any()))
                .thenAnswer(inv -> new org.apache.maven.impl.DefaultProducedArtifact(session, inv.getArgument(1)));
        when(session.toArtifact(any(org.apache.maven.api.Artifact.class)))
                .thenAnswer(inv -> ((org.apache.maven.impl.DefaultArtifact) inv.getArgument(0)).getArtifact());

        mavenProject.getMutableProject().initialize(LegacyProjectAdapter.snapshot(session, mavenProject));
        return mavenProject;
    }
}
