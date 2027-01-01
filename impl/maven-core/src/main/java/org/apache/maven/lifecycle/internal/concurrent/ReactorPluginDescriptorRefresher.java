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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.ArtifactUtils;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptorBuilder;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.configuration.PlexusConfigurationException;

/**
 * Re-reads a reactor plugin's own descriptor from its current build output or
 * packaged artifact before a consumer goal executes. The shared plugin planning
 * step resolves and caches descriptors once; a reactor plugin rebuilt across a
 * clean boundary can regenerate its descriptor, so each consumer execution uses
 * the descriptor belonging to the plugin build that is ready for that
 * generation.
 */
final class ReactorPluginDescriptorRefresher {

    private static final String PLUGIN_XML = "META-INF/maven/plugin.xml";

    private ReactorPluginDescriptorRefresher() {}

    static void refreshReactorPluginDescriptors(BuildPlan plan, BuildStep step, List<MojoExecution> executions)
            throws IOException {
        for (MojoExecution execution : executions) {
            MojoDescriptor mojoDescriptor = execution.getMojoDescriptor();
            if (mojoDescriptor == null || mojoDescriptor.getPluginDescriptor() == null) {
                continue;
            }
            PluginDescriptor cached = mojoDescriptor.getPluginDescriptor();
            Plugin plugin = cached.getPlugin();
            if (plugin == null) {
                continue;
            }
            MavenProject pluginProject = plan.findReactorProject(plugin);
            if (pluginProject == null || pluginProject == step.project) {
                continue;
            }
            PluginDescriptor fresh = readFreshDescriptor(pluginProject, cached);
            if (fresh == null) {
                continue;
            }
            MojoDescriptor freshMojo = fresh.getMojo(execution.getGoal());
            if (freshMojo != null) {
                execution.setMojoDescriptor(freshMojo);
            }
        }
    }

    private static PluginDescriptor readFreshDescriptor(MavenProject pluginProject, PluginDescriptor cached)
            throws IOException {
        if (pluginProject.getBuild() != null && pluginProject.getBuild().getOutputDirectory() != null) {
            File outputDirectory = new File(pluginProject.getBuild().getOutputDirectory());
            File pluginXml = new File(outputDirectory, PLUGIN_XML);
            if (pluginXml.isFile()) {
                return parse(pluginXml, cached, outputDirectory);
            }
        }
        File artifactFile = pluginProject.getArtifact() != null
                ? pluginProject.getArtifact().getFile()
                : null;
        if (artifactFile == null
                && cached.getPluginArtifact() != null
                && cached.getPluginArtifact().getFile() != null) {
            artifactFile = cached.getPluginArtifact().getFile();
        }
        if (artifactFile == null || !artifactFile.exists()) {
            return null;
        }
        if (artifactFile.isDirectory()) {
            File pluginXml = new File(artifactFile, PLUGIN_XML);
            return pluginXml.isFile() ? parse(pluginXml, cached, artifactFile) : null;
        }
        try (JarFile jar = new JarFile(artifactFile, false)) {
            ZipEntry entry = jar.getEntry(PLUGIN_XML);
            if (entry == null) {
                return null;
            }
            try (InputStream in = jar.getInputStream(entry)) {
                return attachMetadata(
                        new PluginDescriptorBuilder().build(in, artifactFile.getAbsolutePath() + "!/" + PLUGIN_XML),
                        cached,
                        artifactFile);
            } catch (PlexusConfigurationException e) {
                throw new IOException("Failed to parse reactor plugin descriptor " + artifactFile, e);
            }
        }
    }

    private static PluginDescriptor parse(File pluginXml, PluginDescriptor cached, File artifactFile)
            throws IOException {
        try (InputStream in = Files.newInputStream(pluginXml.toPath())) {
            return attachMetadata(
                    new PluginDescriptorBuilder().build(in, pluginXml.getAbsolutePath()), cached, artifactFile);
        } catch (PlexusConfigurationException e) {
            throw new IOException("Failed to parse reactor plugin descriptor " + pluginXml, e);
        }
    }

    private static PluginDescriptor attachMetadata(PluginDescriptor fresh, PluginDescriptor cached, File artifactFile) {
        fresh.setPlugin(cached.getPlugin());
        fresh.setPluginArtifact(copyPluginArtifact(cached.getPluginArtifact(), artifactFile));
        fresh.setRequiredMavenVersion(cached.getRequiredMavenVersion());
        fresh.setIntroducedDependencyArtifacts(cached.getIntroducedDependencyArtifacts());
        // The realm, artifacts and dependency node are runtime data populated by the plugin realm cache for
        // the current artifact identity, not metadata to inherit from the previous generation's descriptor.
        return fresh;
    }

    private static Artifact copyPluginArtifact(Artifact cached, File artifactFile) {
        if (cached == null) {
            return null;
        }
        Artifact copy = ArtifactUtils.copyArtifact(cached);
        if (artifactFile != null) {
            copy.setFile(artifactFile);
        }
        return copy;
    }
}
