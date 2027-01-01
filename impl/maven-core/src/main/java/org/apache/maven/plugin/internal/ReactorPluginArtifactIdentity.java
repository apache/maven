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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;

/**
 * Computes a content identity for a reactor plugin and its reactor dependencies.
 * <p>
 * Ordinary plugins resolved from repositories keep the regular plugin realm cache key. A plugin that is built in the
 * current reactor may change its classes, resources or reactor dependencies across a clean boundary while retaining
 * the same coordinates; the identity distinguishes those runtime artifacts so the plugin realm cache does not reuse
 * a realm loaded from an earlier generation.
 */
final class ReactorPluginArtifactIdentity {

    private ReactorPluginArtifactIdentity() {}

    /**
     * Returns a SHA-256 identity of the reactor plugin artifact and its reactor dependencies, or {@code null} when the
     * plugin is not part of the current reactor.
     */
    static String compute(Plugin plugin, PluginDescriptor descriptor, MavenSession session) {
        if (plugin == null
                || session == null
                || session.getProjects() == null
                || session.getProjects().isEmpty()) {
            return null;
        }
        List<MavenProject> projects = session.getProjects();
        MavenProject pluginProject =
                findReactorProject(projects, plugin.getGroupId(), plugin.getArtifactId(), plugin.getVersion());
        if (pluginProject == null) {
            return null;
        }

        Map<String, File> inputs = new TreeMap<>();
        if (descriptor != null && descriptor.getPluginArtifact() != null) {
            addInput(inputs, descriptor.getPluginArtifact().getFile());
        }
        addProjectInputs(inputs, pluginProject);

        Set<Artifact> artifacts = pluginProject.getArtifacts();
        if (artifacts != null) {
            for (Artifact artifact : artifacts) {
                addReactorArtifact(inputs, projects, artifact);
            }
        }
        if (descriptor != null && descriptor.getArtifacts() != null) {
            for (Artifact artifact : descriptor.getArtifacts()) {
                addReactorArtifact(inputs, projects, artifact);
            }
        }
        for (Dependency dependency : pluginProject.getDependencies()) {
            MavenProject dependencyProject = findReactorProject(
                    projects, dependency.getGroupId(), dependency.getArtifactId(), dependency.getVersion());
            if (dependencyProject != null) {
                addProjectInputs(inputs, dependencyProject);
            }
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (File input : inputs.values()) {
                updateDigest(digest, input);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            // Never collapse an unreadable identity into the ordinary key: that could select a stale cached realm.
            return "unreadable:" + e.getClass().getName();
        }
    }

    private static void addReactorArtifact(Map<String, File> inputs, List<MavenProject> projects, Artifact artifact) {
        if (artifact == null) {
            return;
        }
        MavenProject dependencyProject = findReactorProject(
                projects,
                artifact.getGroupId(),
                artifact.getArtifactId(),
                artifact.getVersion(),
                artifact.getBaseVersion());
        if (dependencyProject != null) {
            addInput(inputs, artifact.getFile());
            addProjectInputs(inputs, dependencyProject);
        }
    }

    private static void addProjectInputs(Map<String, File> inputs, MavenProject project) {
        if (project.getArtifact() != null) {
            addInput(inputs, project.getArtifact().getFile());
        }
        if (project.getBuild() != null && project.getBuild().getOutputDirectory() != null) {
            addInput(inputs, resolveProjectFile(project, project.getBuild().getOutputDirectory()));
        }
    }

    private static File resolveProjectFile(MavenProject project, String path) {
        File file = new File(path);
        if (!file.isAbsolute() && project.getBasedir() != null) {
            file = new File(project.getBasedir(), path);
        }
        return file;
    }

    private static void addInput(Map<String, File> inputs, File file) {
        if (file != null) {
            inputs.putIfAbsent(file.getAbsoluteFile().toPath().normalize().toString(), file);
        }
    }

    private static MavenProject findReactorProject(
            List<MavenProject> projects, String groupId, String artifactId, String... versions) {
        if (groupId == null || artifactId == null) {
            return null;
        }
        for (MavenProject candidate : projects) {
            if (!Objects.equals(candidate.getGroupId(), groupId)
                    || !Objects.equals(candidate.getArtifactId(), artifactId)) {
                continue;
            }
            if (versions.length == 0 || versions[0] == null) {
                return candidate;
            }
            for (String version : versions) {
                if (version != null && Objects.equals(candidate.getVersion(), version)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static void updateDigest(MessageDigest digest, File file) throws IOException {
        String path = file.getAbsolutePath().replace(File.separatorChar, '/');
        update(digest, (file.isDirectory() ? "dir|" : file.isFile() ? "file|" : "missing|") + path + "\n");
        if (file.isDirectory()) {
            List<Path> files;
            try (Stream<Path> stream = Files.walk(file.toPath())) {
                files = stream.filter(Files::isRegularFile)
                        .sorted((a, b) -> a.toString().compareTo(b.toString()))
                        .toList();
            }
            for (Path entry : files) {
                String relative = file.toPath().relativize(entry).toString().replace(File.separatorChar, '/');
                update(digest, "entry|" + relative + "|" + Files.size(entry) + "|");
                digest.update(Files.readAllBytes(entry));
                digest.update((byte) '\n');
            }
        } else if (file.isFile()) {
            update(digest, "length|" + file.length() + "|");
            byte[] buffer = new byte[8192];
            try (InputStream in = Files.newInputStream(file.toPath())) {
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            digest.update((byte) '\n');
        }
    }

    private static void update(MessageDigest digest, String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8));
    }
}
