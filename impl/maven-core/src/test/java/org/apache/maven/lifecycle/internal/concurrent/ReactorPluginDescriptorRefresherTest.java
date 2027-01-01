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
package org.apache.maven.lifecycle.internal.concurrent;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.handler.ArtifactHandler;
import org.apache.maven.model.Build;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.eclipse.aether.graph.DependencyNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReactorPluginDescriptorRefresherTest {

    private static final String GROUP = "phase6.audit";
    private static final String ARTIFACT_ID = "phase6-maven-plugin";
    private static final String VERSION = "1.0";

    @TempDir
    Path tempDir;

    @Test
    void refreshesDescriptorFromOutputDirectoryAndClearsRuntimeMetadata() throws IOException {
        Path output = tempDir.resolve("plugin/target/classes");
        writeDescriptor(output.resolve("META-INF/maven/plugin.xml"), "releaseFile");
        MavenProject pluginProject = project(ARTIFACT_ID, output);
        Artifact pluginArtifact = artifact(
                ARTIFACT_ID,
                tempDir.resolve("plugin/target/phase6-maven-plugin-1.0.jar").toFile());
        pluginProject.setArtifact(pluginArtifact);
        MavenProject consumer = project("app", tempDir.resolve("app/target/classes"));

        Plugin plugin = plugin();
        PluginDescriptor cached = cachedDescriptor(
                plugin, artifact(ARTIFACT_ID, tempDir.resolve("stale.jar").toFile()));
        MojoExecution execution = new MojoExecution(mojo(cached, "mark"), "bind-mark");
        BuildPlan plan = new BuildPlan(Map.of(pluginProject, List.of(), consumer, List.of()));
        BuildStep step = new BuildStep("compile", consumer, null);

        ReactorPluginDescriptorRefresher.refreshReactorPluginDescriptors(plan, step, List.of(execution));

        MojoDescriptor refreshed = execution.getMojoDescriptor();
        assertNotSame(cached.getMojos().get(0), refreshed);
        PluginDescriptor fresh = refreshed.getPluginDescriptor();
        assertNotSame(cached, fresh);
        assertSame(plugin, fresh.getPlugin());
        assertEquals(List.of("markerName", "outputDirectory", "releaseFile"), parameterNames(refreshed));
        assertTrue(fresh.getClassRealm() == null, "runtime realm must not be copied from cached descriptor");
        assertNull(fresh.getArtifacts());
        assertNull(fresh.getDependencyNode());
        assertEquals(cached.getIntroducedDependencyArtifacts(), fresh.getIntroducedDependencyArtifacts());
        assertEquals(output.toFile(), fresh.getPluginArtifact().getFile());
        assertNotSame(cached.getPluginArtifact(), fresh.getPluginArtifact());
        assertEquals(
                tempDir.resolve("stale.jar").toFile(),
                cached.getPluginArtifact().getFile());
    }

    @Test
    void refreshesDescriptorFromJarWhenNoOutputDescriptorExists() throws IOException {
        Path output = tempDir.resolve("plugin/target/classes-missing");
        Path jar = tempDir.resolve("plugin/target/phase6-maven-plugin-1.0.jar");
        writeJarDescriptor(jar, "renamedReleaseFile");
        MavenProject pluginProject = project(ARTIFACT_ID, output);
        Artifact pluginArtifact = artifact(ARTIFACT_ID, jar.toFile());
        pluginProject.setArtifact(pluginArtifact);
        MavenProject consumer = project("app", tempDir.resolve("app/target/classes"));

        PluginDescriptor cached = cachedDescriptor(
                plugin(), artifact(ARTIFACT_ID, tempDir.resolve("stale.jar").toFile()));
        MojoExecution execution = new MojoExecution(mojo(cached, "mark"), "bind-mark");
        BuildPlan plan = new BuildPlan(Map.of(pluginProject, List.of(), consumer, List.of()));
        BuildStep step = new BuildStep("compile", consumer, null);

        ReactorPluginDescriptorRefresher.refreshReactorPluginDescriptors(plan, step, List.of(execution));

        PluginDescriptor fresh = execution.getMojoDescriptor().getPluginDescriptor();
        assertEquals(
                List.of("markerName", "outputDirectory", "renamedReleaseFile"),
                parameterNames(execution.getMojoDescriptor()));
        assertNull(fresh.getClassRealm());
        assertNull(fresh.getArtifacts());
        assertNull(fresh.getDependencyNode());
        assertEquals(jar.toFile(), fresh.getPluginArtifact().getFile());
        assertFalse(parameterNames(execution.getMojoDescriptor()).contains("releaseFile"));
    }

    private static PluginDescriptor cachedDescriptor(Plugin plugin, Artifact cachedArtifact) {
        PluginDescriptor descriptor = new PluginDescriptor();
        descriptor.setPlugin(plugin);
        descriptor.setPluginArtifact(cachedArtifact);
        descriptor.setArtifacts(List.of(cachedArtifact));
        descriptor.setDependencyNode(mock(DependencyNode.class));
        descriptor.setClassRealm(mock(ClassRealm.class));
        descriptor.setRequiredMavenVersion("3.9.9");
        descriptor.setIntroducedDependencyArtifacts(Set.of(cachedArtifact));
        MojoDescriptor mojo = new MojoDescriptor();
        mojo.setGoal("mark");
        mojo.setPluginDescriptor(descriptor);
        descriptor.addComponentDescriptor(mojo);
        return descriptor;
    }

    private static MojoDescriptor mojo(PluginDescriptor descriptor, String goal) {
        MojoDescriptor mojo = new MojoDescriptor();
        mojo.setGoal(goal);
        mojo.setPluginDescriptor(descriptor);
        return mojo;
    }

    private static List<String> parameterNames(MojoDescriptor mojo) {
        return mojo.getParameters().stream()
                .map(parameter -> parameter.getName())
                .toList();
    }

    private static void writeDescriptor(Path file, String extraParameter) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, descriptorXml(extraParameter), StandardCharsets.UTF_8);
    }

    private static void writeJarDescriptor(Path jar, String extraParameter) throws IOException {
        Files.createDirectories(jar.getParent());
        try (OutputStream out = Files.newOutputStream(jar);
                JarOutputStream jarOut = new JarOutputStream(out)) {
            jarOut.putNextEntry(new JarEntry("META-INF/maven/plugin.xml"));
            jarOut.write(descriptorXml(extraParameter).getBytes(StandardCharsets.UTF_8));
            jarOut.closeEntry();
        }
    }

    private static String descriptorXml(String extraParameter) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<plugin>\n"
                + "  <name>phase6-maven-plugin</name>\n"
                + "  <description></description>\n"
                + "  <groupId>phase6.audit</groupId>\n"
                + "  <artifactId>phase6-maven-plugin</artifactId>\n"
                + "  <version>1.0</version>\n"
                + "  <goalPrefix>phase6</goalPrefix>\n"
                + "  <isolatedRealm>false</isolatedRealm>\n"
                + "  <inheritedByDefault>true</inheritedByDefault>\n"
                + "  <requiredJavaVersion>17</requiredJavaVersion>\n"
                + "  <requiredMavenVersion>3.9.9</requiredMavenVersion>\n"
                + "  <mojos>\n"
                + "    <mojo>\n"
                + "      <goal>mark</goal>\n"
                + "      <phase>compile</phase>\n"
                + "      <implementation>phase6.plugin.MarkMojo</implementation>\n"
                + "      <language>java</language>\n"
                + "      <instantiationStrategy>per-lookup</instantiationStrategy>\n"
                + "      <executionStrategy>once-per-session</executionStrategy>\n"
                + "      <threadSafe>true</threadSafe>\n"
                + "      <parameters>\n"
                + "        <parameter><name>markerName</name><type>java.lang.String</type><required>false</required><editable>true</editable></parameter>\n"
                + "        <parameter><name>outputDirectory</name><type>java.io.File</type><required>true</required><editable>true</editable></parameter>\n"
                + "        <parameter><name>"
                + extraParameter
                + "</name><type>java.io.File</type><required>false</required><editable>true</editable></parameter>\n"
                + "      </parameters>\n"
                + "    </mojo>\n"
                + "  </mojos>\n"
                + "  <dependencies/>\n"
                + "</plugin>\n";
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

    private static Plugin plugin() {
        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId(ARTIFACT_ID);
        plugin.setVersion(VERSION);
        return plugin;
    }

    private static Artifact artifact(String artifactId, java.io.File file) {
        ArtifactHandler handler = mock(ArtifactHandler.class);
        when(handler.getExtension()).thenReturn("jar");
        when(handler.getClassifier()).thenReturn("");
        when(handler.getLanguage()).thenReturn("java");
        Artifact artifact = mock(Artifact.class);
        when(artifact.getGroupId()).thenReturn(GROUP);
        when(artifact.getArtifactId()).thenReturn(artifactId);
        when(artifact.getVersion()).thenReturn(VERSION);
        when(artifact.getBaseVersion()).thenReturn(VERSION);
        when(artifact.getType()).thenReturn("maven-plugin");
        when(artifact.getScope()).thenReturn("runtime");
        when(artifact.getArtifactHandler()).thenReturn(handler);
        when(artifact.getFile()).thenReturn(file);
        return artifact;
    }
}
