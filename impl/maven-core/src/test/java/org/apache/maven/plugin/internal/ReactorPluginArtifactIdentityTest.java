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
package org.apache.maven.plugin.internal;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Build;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReactorPluginArtifactIdentityTest {

    private static final String GROUP = "phase6.audit";
    private static final String VERSION = "1.0";

    @TempDir
    Path tempDir;

    @Test
    void externalPluginKeepsOrdinaryCacheIdentity() {
        MavenSession session = mock(MavenSession.class);
        when(session.getProjects()).thenReturn(List.of());
        Plugin plugin = plugin("external-plugin");

        assertNull(ReactorPluginArtifactIdentity.compute(plugin, descriptor(null), session));
    }

    @Test
    void reactorPluginIdentityTracksArtifactContentNotTimestamps() throws Exception {
        Path output = tempDir.resolve("plugin/target/classes");
        Files.createDirectories(output.resolve("phase6/plugin"));
        Path classFile = output.resolve("phase6/plugin/MarkMojo.class");
        Files.writeString(classFile, "version-one", StandardCharsets.UTF_8);
        Files.createDirectories(output.resolve("META-INF/maven"));
        Files.writeString(output.resolve("META-INF/maven/plugin.xml"), "<plugin/>", StandardCharsets.UTF_8);

        MavenProject pluginProject = project("phase6-maven-plugin", output);
        MavenSession session = session(pluginProject);
        Plugin plugin = plugin("phase6-maven-plugin");
        PluginDescriptor descriptor = descriptor(artifact("phase6-maven-plugin", output.toFile()));

        String first = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);
        assertNotNull(first);

        Files.writeString(classFile, "version-one", StandardCharsets.UTF_8);
        classFile.toFile().setLastModified(classFile.toFile().lastModified() + 5000);
        assertEquals(first, ReactorPluginArtifactIdentity.compute(plugin, descriptor, session));

        Files.writeString(classFile, "version-two", StandardCharsets.UTF_8);
        String changedClass = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);
        assertNotEquals(first, changedClass);

        Files.writeString(output.resolve("resource.txt"), "resource-version", StandardCharsets.UTF_8);
        String changedResource = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);
        assertNotEquals(changedClass, changedResource);
    }

    @Test
    void reactorDependencyContentChangesPluginIdentity() throws Exception {
        Path pluginOutput = tempDir.resolve("plugin/target/classes");
        Files.createDirectories(pluginOutput);
        Files.writeString(pluginOutput.resolve("MarkMojo.class"), "plugin", StandardCharsets.UTF_8);
        MavenProject pluginProject = project("phase6-maven-plugin", pluginOutput);

        Path dependencyOutput = tempDir.resolve("lib/target/classes");
        Files.createDirectories(dependencyOutput);
        Path libClass = dependencyOutput.resolve("Lib.class");
        Files.writeString(libClass, "dependency-one", StandardCharsets.UTF_8);
        MavenProject dependencyProject = project("phase6-lib", dependencyOutput);

        Artifact dependencyArtifact = artifact("phase6-lib", dependencyOutput.toFile());
        pluginProject.setArtifacts(new LinkedHashSet<>(List.of(dependencyArtifact)));
        MavenSession session = session(pluginProject, dependencyProject);
        Plugin plugin = plugin("phase6-maven-plugin");
        PluginDescriptor descriptor = descriptor(artifact("phase6-maven-plugin", pluginOutput.toFile()));

        String first = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);
        Files.writeString(libClass, "dependency-two", StandardCharsets.UTF_8);
        String second = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);

        assertNotNull(first);
        assertNotEquals(first, second);
    }

    @Test
    void missingReactorArtifactDoesNotCollapseIntoOrdinaryIdentity() throws Exception {
        Path output = tempDir.resolve("plugin/target/classes");
        Files.createDirectories(output);
        Path missing = tempDir.resolve("missing-classes");
        MavenProject pluginProject = project("phase6-maven-plugin", output);
        MavenSession session = session(pluginProject);
        Plugin plugin = plugin("phase6-maven-plugin");
        PluginDescriptor descriptor = descriptor(artifact("phase6-maven-plugin", missing.toFile()));

        String missingIdentity = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);
        Files.createDirectories(missing);
        Files.writeString(missing.resolve("MarkMojo.class"), "present", StandardCharsets.UTF_8);
        String presentIdentity = ReactorPluginArtifactIdentity.compute(plugin, descriptor, session);

        assertNotNull(missingIdentity);
        assertNotEquals(missingIdentity, presentIdentity);
    }

    private static Plugin plugin(String artifactId) {
        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId(artifactId);
        plugin.setVersion(VERSION);
        return plugin;
    }

    private static MavenProject project(String artifactId, Path outputDirectory) {
        MavenProject project = new MavenProject();
        project.setGroupId(GROUP);
        project.setArtifactId(artifactId);
        project.setVersion(VERSION);
        project.setFile(
                outputDirectory.getParent().getParent().resolve("pom.xml").toFile());
        Build build = new Build();
        build.setOutputDirectory(outputDirectory.toString());
        project.getModel().setBuild(build);
        return project;
    }

    private static MavenSession session(MavenProject... projects) {
        MavenSession session = mock(MavenSession.class);
        when(session.getProjects()).thenReturn(new ArrayList<>(List.of(projects)));
        return session;
    }

    private static Artifact artifact(String artifactId, File file) {
        Artifact artifact = mock(Artifact.class);
        when(artifact.getGroupId()).thenReturn(GROUP);
        when(artifact.getArtifactId()).thenReturn(artifactId);
        when(artifact.getVersion()).thenReturn(VERSION);
        when(artifact.getBaseVersion()).thenReturn(VERSION);
        when(artifact.getFile()).thenReturn(file);
        return artifact;
    }

    private static PluginDescriptor descriptor(Artifact pluginArtifact) {
        PluginDescriptor descriptor = new PluginDescriptor();
        descriptor.setPluginArtifact(pluginArtifact);
        return descriptor;
    }
}
