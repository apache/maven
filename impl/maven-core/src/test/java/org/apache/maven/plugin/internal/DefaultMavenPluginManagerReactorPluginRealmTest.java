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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.maven.api.services.MessageBuilderFactory;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.handler.ArtifactHandler;
import org.apache.maven.classrealm.ClassRealmManager;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Build;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.DefaultPluginRealmCache;
import org.apache.maven.plugin.ExtensionRealmCache;
import org.apache.maven.plugin.PluginArtifactsCache;
import org.apache.maven.plugin.PluginDescriptorCache;
import org.apache.maven.plugin.PluginResolutionException;
import org.apache.maven.plugin.PluginValidationManager;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugin.version.PluginVersionResolver;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.resolution.DependencyResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultMavenPluginManagerReactorPluginRealmTest {

    private static final String GROUP = "phase6.audit";
    private static final String ARTIFACT_ID = "phase6-maven-plugin";
    private static final String VERSION = "1.0";

    @TempDir
    Path tempDir;

    @Test
    void changedReactorArtifactCreatesNewRealmWithoutReplacingOldDescriptorRealm() throws Exception {
        TestFixture fixture = fixture();
        PluginDescriptor first = fixture.descriptor();
        fixture.manager.setupPluginRealm(first, fixture.session, null, null, null);
        assertSame(fixture.realm1, first.getClassRealm());

        Files.writeString(fixture.output.resolve("MarkMojo.class"), "version-two", StandardCharsets.UTF_8);
        PluginDescriptor second = fixture.descriptor();
        fixture.manager.setupPluginRealm(second, fixture.session, null, null, null);
        assertSame(fixture.realm2, second.getClassRealm());
        assertSame(fixture.realm1, first.getClassRealm(), "active older descriptor must keep its realm");

        PluginDescriptor unchanged = fixture.descriptor();
        fixture.manager.setupPluginRealm(unchanged, fixture.session, null, null, null);
        assertSame(fixture.realm2, unchanged.getClassRealm(), "unchanged artifact must reuse its realm");

        verify(fixture.classRealmManager, times(2)).createPluginRealm(any(), any(), any(), any(), any());
    }

    @Test
    void realmCreationFailureDoesNotPoisonReactorPluginRealmCache() throws Exception {
        TestFixture fixture = fixture();
        PluginDescriptor descriptor = fixture.descriptor();
        when(fixture.resolver.resolvePluginAndFlatten(any(), any(), any(), any(), any()))
                .thenThrow(new PluginResolutionException(fixture.plugin, new IOException("resolution failure")))
                .thenReturn(fixture.result);

        assertThrows(
                PluginResolutionException.class,
                () -> fixture.manager.setupPluginRealm(descriptor, fixture.session, null, null, null));

        fixture.manager.setupPluginRealm(descriptor, fixture.session, null, null, null);
        assertSame(fixture.realm1, descriptor.getClassRealm());
        verify(fixture.classRealmManager, times(1)).createPluginRealm(any(), any(), any(), any(), any());
    }

    private TestFixture fixture() throws Exception {
        Path output = tempDir.resolve("plugin/target/classes");
        Files.createDirectories(output);
        Files.writeString(output.resolve("MarkMojo.class"), "version-one", StandardCharsets.UTF_8);

        MavenProject pluginProject = new MavenProject();
        pluginProject.setGroupId(GROUP);
        pluginProject.setArtifactId(ARTIFACT_ID);
        pluginProject.setVersion(VERSION);
        pluginProject.setFile(tempDir.resolve("plugin/pom.xml").toFile());
        Build build = new Build();
        build.setOutputDirectory(output.toString());
        pluginProject.getModel().setBuild(build);

        MavenProject consumerProject = new MavenProject();
        MavenSession session = mock(MavenSession.class);
        when(session.getCurrentProject()).thenReturn(consumerProject);
        when(session.getProjects()).thenReturn(new ArrayList<>(List.of(pluginProject)));
        when(session.getRepositorySession()).thenReturn(mock(RepositorySystemSession.class));

        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId(ARTIFACT_ID);
        plugin.setVersion(VERSION);
        plugin.setDependencies(new ArrayList<>());

        Artifact pluginArtifact = pluginArtifact(output.toFile());
        PluginDescriptor descriptor = new PluginDescriptor();
        descriptor.setPlugin(plugin);
        descriptor.setPluginArtifact(pluginArtifact);
        descriptor.setComponents(new ArrayList<>());

        ClassRealm realm1 = mock(ClassRealm.class);
        when(realm1.getId()).thenReturn("reactor-plugin-realm-1");
        ClassRealm realm2 = mock(ClassRealm.class);
        when(realm2.getId()).thenReturn("reactor-plugin-realm-2");
        ClassRealm apiRealm = mock(ClassRealm.class);
        when(apiRealm.getId()).thenReturn("maven.api");

        ClassRealmManager classRealmManager = mock(ClassRealmManager.class);
        when(classRealmManager.getMavenApiRealm()).thenReturn(apiRealm);
        when(classRealmManager.createPluginRealm(any(), any(), any(), any(), any()))
                .thenReturn(realm1, realm2);

        DependencyNode node = mock(DependencyNode.class);
        DependencyResult result = mock(DependencyResult.class);
        when(result.getRoot()).thenReturn(node);
        when(result.getDependencyNodeResults()).thenReturn(List.of());
        PluginDependenciesResolver resolver = mock(PluginDependenciesResolver.class);
        when(resolver.resolvePluginAndFlatten(any(), any(), any(), any(), any()))
                .thenReturn(result);

        DefaultMavenPluginManager manager = new DefaultMavenPluginManager(
                mock(DefaultPlexusContainer.class),
                classRealmManager,
                mock(PluginDescriptorCache.class),
                new DefaultPluginRealmCache(),
                resolver,
                mock(ExtensionRealmCache.class),
                mock(PluginVersionResolver.class),
                mock(PluginArtifactsCache.class),
                mock(MavenPluginValidator.class),
                List.of(),
                mock(PluginValidationManager.class),
                List.of(),
                mock(MessageBuilderFactory.class));

        TestFixture fixture = new TestFixture();
        fixture.output = output;
        fixture.session = session;
        fixture.manager = manager;
        fixture.plugin = plugin;
        fixture.pluginArtifact = pluginArtifact;
        fixture.resolver = resolver;
        fixture.result = result;
        fixture.classRealmManager = classRealmManager;
        fixture.realm1 = realm1;
        fixture.realm2 = realm2;
        return fixture;
    }

    private static Artifact pluginArtifact(java.io.File file) {
        ArtifactHandler handler = mock(ArtifactHandler.class);
        when(handler.getExtension()).thenReturn("jar");
        when(handler.getClassifier()).thenReturn("");
        when(handler.getLanguage()).thenReturn("java");
        Artifact artifact = mock(Artifact.class);
        when(artifact.getGroupId()).thenReturn(GROUP);
        when(artifact.getArtifactId()).thenReturn(ARTIFACT_ID);
        when(artifact.getVersion()).thenReturn(VERSION);
        when(artifact.getBaseVersion()).thenReturn(VERSION);
        when(artifact.getType()).thenReturn("maven-plugin");
        when(artifact.getArtifactHandler()).thenReturn(handler);
        when(artifact.getFile()).thenReturn(file);
        return artifact;
    }

    private static final class TestFixture {
        Path output;
        MavenSession session;
        DefaultMavenPluginManager manager;
        Plugin plugin;
        Artifact pluginArtifact;
        PluginDependenciesResolver resolver;
        DependencyResult result;
        ClassRealmManager classRealmManager;
        ClassRealm realm1;
        ClassRealm realm2;

        PluginDescriptor descriptor() {
            PluginDescriptor descriptor = new PluginDescriptor();
            descriptor.setPlugin(plugin);
            descriptor.setPluginArtifact(pluginArtifact);
            descriptor.setComponents(new ArrayList<>());
            return descriptor;
        }
    }
}
