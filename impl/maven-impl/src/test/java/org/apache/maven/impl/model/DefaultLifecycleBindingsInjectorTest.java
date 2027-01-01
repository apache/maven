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
package org.apache.maven.impl.model;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.maven.api.Constants;
import org.apache.maven.api.Lifecycle;
import org.apache.maven.api.Packaging;
import org.apache.maven.api.model.Build;
import org.apache.maven.api.model.Dependency;
import org.apache.maven.api.model.InputLocation;
import org.apache.maven.api.model.InputSource;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.model.Plugin;
import org.apache.maven.api.model.PluginContainer;
import org.apache.maven.api.model.PluginExecution;
import org.apache.maven.api.model.PluginManagement;
import org.apache.maven.api.services.BuilderProblem.Severity;
import org.apache.maven.api.services.LifecycleRegistry;
import org.apache.maven.api.services.ModelBuilderRequest;
import org.apache.maven.api.services.ModelProblem.Version;
import org.apache.maven.api.services.ModelProblemCollector;
import org.apache.maven.api.services.PackagingRegistry;
import org.apache.maven.api.xml.XmlNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultLifecycleBindingsInjectorTest {

    @Test
    void warningDefaultsToEnabledAndUserPropertyOverridesSystemProperty() {
        assertWarning(null, true);
        ModelBuilderRequest request = mock(ModelBuilderRequest.class);
        assertWarning(request, true);
        String key = Constants.MAVEN_WARN_CROSS_LIFECYCLE_MANAGED_EXECUTION;
        when(request.getSystemProperties()).thenReturn(Map.of(key, "false"));
        assertWarning(request, false);
        when(request.getUserProperties()).thenReturn(Map.of(key, "true"));
        assertWarning(request, true);
        when(request.getUserProperties()).thenReturn(Map.of(key, "false"));
        assertWarning(request, false);
    }

    private void assertWarning(ModelBuilderRequest request, boolean expected) {
        InputSource source = InputSource.of("test", "test.xml");
        Plugin lifecyclePlugin = plugin("1", execution("default-clean", "clean", source), source);
        Plugin managedPlugin = plugin("1", execution("managed-initialize", "initialize", source), source);
        Packaging packaging = mock(Packaging.class);
        PackagingRegistry packagingRegistry = mock(PackagingRegistry.class);
        when(packagingRegistry.lookup("jar")).thenReturn(Optional.of(packaging));
        when(packaging.plugins())
                .thenReturn(Map.of(
                        "clean",
                        PluginContainer.newBuilder()
                                .plugins(List.of(lifecyclePlugin))
                                .build()));
        Model model = Model.newBuilder()
                .packaging("jar")
                .build(Build.newBuilder()
                        .pluginManagement(PluginManagement.newBuilder()
                                .plugins(List.of(managedPlugin))
                                .build())
                        .build())
                .build();
        ModelProblemCollector problems = mock(ModelProblemCollector.class);
        new DefaultLifecycleBindingsInjector(mock(LifecycleRegistry.class), packagingRegistry)
                .injectLifecycleBindings(model, request, problems);
        if (expected) {
            verify(problems)
                    .add(
                            eq(Severity.WARNING),
                            eq(Version.BASE),
                            org.mockito.ArgumentMatchers.anyString(),
                            org.mockito.ArgumentMatchers.any(InputLocation.class));
        } else {
            verifyNoInteractions(problems);
        }
    }

    @Test
    void mergePluginManagementOnlyActivatesExecutionsFromTheSameLifecycle() {
        InputSource lifecycleSource = InputSource.of("lifecycle", "lifecycle.xml");
        InputSource managementSource = InputSource.of("plugin-management", "pom.xml");

        PluginExecution lifecycleExecution = execution("default-clean", "clean", lifecycleSource);
        Plugin lifecyclePlugin = plugin("lifecycle-version", lifecycleExecution, lifecycleSource)
                .withConfiguration(configuration("shared", "lifecycle", "lifecycle", "default"));

        PluginExecution sameLifecycleExecution = execution("managed-clean", "clean", managementSource);
        PluginExecution crossLifecycleExecution = execution("managed-initialize", "initialize", managementSource);
        PluginExecution defaultPhaseExecution = execution("managed-default-phase", null, managementSource);
        Plugin managedPlugin = Plugin.newBuilder(plugin(
                        "managed-version",
                        managementSource,
                        sameLifecycleExecution,
                        crossLifecycleExecution,
                        defaultPhaseExecution))
                .configuration(configuration("shared", "managed", "managed", "configured"))
                .extensions("true")
                .inherited("false")
                .dependencies(List.of(Dependency.newBuilder()
                        .groupId("org.apache.maven.test")
                        .artifactId("managed-dependency")
                        .version("1")
                        .build()))
                .build();

        Model target = Model.newBuilder()
                .build(Build.newBuilder()
                        .pluginManagement(PluginManagement.newBuilder()
                                .plugins(List.of(managedPlugin))
                                .build())
                        .build())
                .build();
        Model source = Model.newBuilder()
                .build(Build.newBuilder().plugins(List.of(lifecyclePlugin)).build())
                .build();
        ModelProblemCollector problems = mock(ModelProblemCollector.class);

        Model resultModel = new DefaultLifecycleBindingsInjector.LifecycleBindingsMerger(
                        Map.of("clean", "clean", "initialize", "default"), problems)
                .merge(target, source);

        ArgumentCaptor<String> warning = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<InputLocation> location = ArgumentCaptor.forClass(InputLocation.class);
        verify(problems).add(eq(Severity.WARNING), eq(Version.BASE), warning.capture(), location.capture());
        assertTrue(warning.getValue().contains("managed-initialize"));
        assertTrue(warning.getValue().contains("org.apache.maven.plugins:maven-clean-plugin"));
        assertTrue(warning.getValue().contains("initialize"));
        assertEquals(crossLifecycleExecution.getLocation(""), location.getValue());

        Plugin result = resultModel.getBuild().getPlugins().get(0);
        XmlNode resultConfiguration = result.getConfiguration();

        assertEquals("managed-version", result.getVersion());
        assertEquals("managed", resultConfiguration.child("shared").value());
        assertEquals("configured", resultConfiguration.child("managed").value());
        assertEquals("default", resultConfiguration.child("lifecycle").value());
        assertEquals(3, result.getExecutions().size());
        assertFalse(
                result.getExecutions().stream().anyMatch(e -> "managed-initialize".equals(e.getId())),
                "Cross-lifecycle managed execution should be filtered out");
        assertEquals(
                Set.of("default-clean", "managed-clean", "managed-default-phase"),
                result.getExecutions().stream().map(PluginExecution::getId).collect(Collectors.toSet()));
        assertEquals(
                List.of("managed-dependency"),
                result.getDependencies().stream().map(Dependency::getArtifactId).toList());
        assertEquals("true", result.getExtensions());
        assertEquals("false", result.getInherited());
        assertEquals("plugin-management", result.getLocation("").getSource().getModelId());
        assertEquals(
                "plugin-management", result.getLocation("version").getSource().getModelId());
        assertEquals(
                "lifecycle",
                result.getExecutions().stream()
                        .filter(execution -> "default-clean".equals(execution.getId()))
                        .findFirst()
                        .orElseThrow()
                        .getLocation("")
                        .getSource()
                        .getModelId());
    }

    @Test
    void retainsDifferentPhasesInRegisteredLifecycle() {
        assertManagedPhaseRetained("custom-prepare", "custom-finish", true, true);
    }

    @Test
    void excludesNonmatchingUnknownPhase() {
        assertManagedPhaseRetained("custom-prepare", "custom-finish", false, false);
    }

    @Test
    void retainsMatchingUnknownPhase() {
        assertManagedPhaseRetained("custom-prepare", "custom-prepare", false, true);
    }

    private void assertManagedPhaseRetained(
            String boundPhase, String managedPhase, boolean registered, boolean retained) {
        Map<String, String> phases =
                registered ? Map.of("custom-prepare", "custom", "custom-finish", "custom") : Map.of();
        InputSource source = InputSource.of("test", "test.xml");
        Model target = Model.newBuilder()
                .build(Build.newBuilder()
                        .pluginManagement(PluginManagement.newBuilder()
                                .plugins(List.of(plugin("1", execution("managed", managedPhase, source), source)))
                                .build())
                        .build())
                .build();
        Model lifecycleModel = Model.newBuilder()
                .build(Build.newBuilder()
                        .plugins(List.of(plugin("1", execution("lifecycle", boundPhase, source), source)))
                        .build())
                .build();
        Model result = new DefaultLifecycleBindingsInjector.LifecycleBindingsMerger(phases, null)
                .merge(target, lifecycleModel);
        assertEquals(
                retained,
                result.getBuild().getPlugins().get(0).getExecutions().stream()
                        .anyMatch(e -> "managed".equals(e.getId())));
    }

    @Test
    void readsAliasesAndNewlyRegisteredPhases() {
        Lifecycle lifecycle = mock(Lifecycle.class);
        Lifecycle.Alias alias = mock(Lifecycle.Alias.class);
        LifecycleRegistry registry = mock(LifecycleRegistry.class);
        when(lifecycle.id()).thenReturn("custom");
        when(lifecycle.aliases()).thenReturn(List.of(alias));
        when(alias.v3Phase()).thenReturn("custom-alias");
        when(registry.stream()).thenAnswer(invocation -> Stream.of(lifecycle));
        when(registry.computePhases(lifecycle)).thenReturn(List.of("custom-start"));
        InputSource source = InputSource.of("test", "test.xml");
        Plugin lifecyclePlugin = plugin("1", execution("lifecycle", "custom-start", source), source);
        Plugin managedPlugin = plugin(
                "1", source, execution("alias", "custom-alias", source), execution("late", "custom-finish", source));
        Packaging packaging = mock(Packaging.class);
        PackagingRegistry packagingRegistry = mock(PackagingRegistry.class);
        when(packagingRegistry.lookup("jar")).thenReturn(Optional.of(packaging));
        when(packaging.plugins())
                .thenReturn(Map.of(
                        "custom",
                        PluginContainer.newBuilder()
                                .plugins(List.of(lifecyclePlugin))
                                .build()));
        DefaultLifecycleBindingsInjector injector = new DefaultLifecycleBindingsInjector(registry, packagingRegistry);
        Model model = Model.newBuilder()
                .packaging("jar")
                .build(Build.newBuilder()
                        .pluginManagement(PluginManagement.newBuilder()
                                .plugins(List.of(managedPlugin))
                                .build())
                        .build())
                .build();
        Model first = injector.injectLifecycleBindings(model, null, null);
        when(registry.computePhases(lifecycle)).thenReturn(List.of("custom-start", "custom-finish"));
        Model second = injector.injectLifecycleBindings(model, null, null);
        assertEquals(
                Set.of("lifecycle", "alias"),
                first.getBuild().getPlugins().get(0).getExecutions().stream()
                        .map(PluginExecution::getId)
                        .collect(Collectors.toSet()));
        assertEquals(
                Set.of("lifecycle", "alias", "late"),
                second.getBuild().getPlugins().get(0).getExecutions().stream()
                        .map(PluginExecution::getId)
                        .collect(Collectors.toSet()));
    }

    private static Plugin plugin(String version, PluginExecution execution, InputSource source) {
        return plugin(version, source, execution);
    }

    private static Plugin plugin(String version, InputSource source, PluginExecution... executions) {
        return Plugin.newBuilder()
                .artifactId("maven-clean-plugin")
                .version(version)
                .executions(List.of(executions))
                .location("", InputLocation.of(1, 1, source))
                .location("version", InputLocation.of(2, 1, source))
                .build();
    }

    private static PluginExecution execution(String id, String phase, InputSource source) {
        return PluginExecution.newBuilder()
                .id(id)
                .phase(phase)
                .goals(List.of("clean"))
                .location("", InputLocation.of(3, 1, source))
                .build();
    }

    private static XmlNode configuration(String name, String value, String secondName, String secondValue) {
        return XmlNode.newBuilder()
                .name("configuration")
                .children(List.of(XmlNode.newInstance(name, value), XmlNode.newInstance(secondName, secondValue)))
                .build();
    }
}
