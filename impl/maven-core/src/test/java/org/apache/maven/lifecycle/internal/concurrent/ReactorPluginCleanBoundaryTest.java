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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.internal.impl.DefaultLifecycleRegistry;
import org.apache.maven.lifecycle.internal.LifecycleTask;
import org.apache.maven.lifecycle.internal.Task;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.PLAN;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.SETUP;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.TEARDOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Graph-level regressions for reactor plugins across clean boundaries.
 * These tests exercise the generated build plan before any mojo execution.
 */
class ReactorPluginCleanBoundaryTest {

    private static final String GROUP = "phase6.reactor";
    private static final String PLUGIN_ARTIFACT = "phase6-maven-plugin";
    private static final String VERSION = "1.0";

    @Test
    void priorGenerationInstallDeployRemainSkipped() {
        Scenario s = basicScenario();
        TestPlan tp = plan(
                s, List.of(new LifecycleTask("package"), new LifecycleTask("clean"), new LifecycleTask("package")));

        for (MavenProject project : tp.plan.getAllProjects().keySet()) {
            for (BuildStep step : tp.plan.steps(project).toList()) {
                if (step.generation == 0 && ("install".equals(step.name) || "deploy".equals(step.name))) {
                    assertTrue(step.skip.get(), project.getArtifactId() + " " + step.name + "#0 must stay skipped");
                }
            }
        }
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void cleanFirstResolvesReactorPluginWithoutCyclicConstraint() {
        Scenario s = basicScenario();
        TestPlan tp = plan(s, List.of(new LifecycleTask("clean"), new LifecycleTask("package")));

        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        BuildStep appPlan = step(tp.plan, s.app, PLAN, 0);
        BuildStep appClean1 = singleStep(tp.plan, s.app, "clean", 1);

        assertFalse(ready2.isSuccessorOf(appClean1), "plugin READY#2 must not wait for consumer clean#1");
        assertTrue(appPlan.isSuccessorOf(ready2), "consumer PLAN must wait for reactor plugin READY#2");

        BuildStep appRoot2 = generationRoot(tp.plan, s.app, 2);
        assertNotNull(appRoot2);
        assertTrue(appRoot2.isSuccessorOf(ready2), "consumer generation#2 must wait for plugin READY#2");
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void compileCleanCompileUsesMatchingGenerationReadiness() {
        Scenario s = basicScenario();
        TestPlan tp = plan(
                s, List.of(new LifecycleTask("compile"), new LifecycleTask("clean"), new LifecycleTask("compile")));

        BuildStep ready0 = singleStep(tp.plan, s.plugin, "ready", 0);
        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        BuildStep appPlan = step(tp.plan, s.app, PLAN, 0);

        assertTrue(appPlan.isSuccessorOf(ready0), "consumer PLAN must bind after earliest plugin READY#0");

        BuildStep appRoot0 = generationRoot(tp.plan, s.app, 0);
        BuildStep appRoot2 = generationRoot(tp.plan, s.app, 2);
        assertNotNull(appRoot0);
        assertNotNull(appRoot2);
        assertTrue(appRoot0.isSuccessorOf(ready0), "consumer generation#0 must wait for plugin READY#0");
        assertTrue(appRoot2.isSuccessorOf(ready2), "consumer generation#2 must wait for plugin READY#2");
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void initializeBuildsReactorPluginAndLibraryOnlyInSameGeneration() {
        Scenario s = libraryScenario();
        TestPlan tp = plan(s, List.of(new LifecycleTask("initialize")));

        BuildStep pluginReady = singleStep(tp.plan, s.plugin, "ready", 0);
        BuildStep pluginCompile = singleStep(tp.plan, s.plugin, "compile", 0);
        BuildStep libraryCompile = singleStep(tp.plan, s.library, "compile", 0);
        BuildStep baseLibraryCompile = singleStep(tp.plan, s.library2, "compile", 0);
        assertFalse(pluginReady.skip.get(), "plugin READY must be enabled for reactor plugin consumption");
        assertFalse(pluginCompile.skip.get(), "plugin compile must be enabled to reach READY");
        assertFalse(libraryCompile.skip.get(), "reactor library compile must be enabled for the plugin");
        assertFalse(baseLibraryCompile.skip.get(), "transitive reactor library compile must be enabled for the plugin");

        for (MavenProject project : tp.plan.getAllProjects().keySet()) {
            for (BuildStep step : tp.plan.steps(project).toList()) {
                if ("install".equals(step.name) || "deploy".equals(step.name)) {
                    assertTrue(step.skip.get(), project.getArtifactId() + " " + step.name + " must stay skipped");
                }
            }
        }
        BuildStep appRoot = generationRoot(tp.plan, s.app, 0);
        assertNotNull(appRoot);
        assertTrue(appRoot.isSuccessorOf(pluginReady));
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void multipleConsumersAndIndependentModuleStayReadyAndParallel() {
        Scenario s = multiConsumerScenario();
        TestPlan tp = plan(
                s, List.of(new LifecycleTask("compile"), new LifecycleTask("clean"), new LifecycleTask("compile")));

        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        for (MavenProject consumer : List.of(s.app, s.secondConsumer)) {
            BuildStep root2 = generationRoot(tp.plan, consumer, 2);
            assertNotNull(root2);
            assertTrue(root2.isSuccessorOf(ready2), consumer.getArtifactId() + " must wait for plugin READY#2");
            assertTrue(step(tp.plan, consumer, PLAN, 0).isSuccessorOf(singleStep(tp.plan, s.plugin, "ready", 0)));
        }
        BuildStep independentRoot2 = generationRoot(tp.plan, s.independent, 2);
        assertNotNull(independentRoot2);
        assertFalse(
                independentRoot2.isSuccessorOf(ready2),
                "independent module must not be serialized behind an unrelated reactor plugin");

        for (BuildStep step : tp.plan.steps(s.plugin).toList()) {
            if (step.generation == 0 && ("install".equals(step.name) || "deploy".equals(step.name))) {
                assertTrue(step.skip.get());
            }
        }
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void explicitInstallRemainsActivePositiveControl() {
        Scenario s = basicScenario();
        TestPlan tp = plan(
                s, List.of(new LifecycleTask("compile"), new LifecycleTask("clean"), new LifecycleTask("install")));

        BuildStep install2 = singleStep(tp.plan, s.app, "install", 2);
        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        assertFalse(install2.skip.get(), "explicitly requested install must stay active");
        BuildStep root2 = generationRoot(tp.plan, s.app, 2);
        assertNotNull(root2);
        assertTrue(root2.isSuccessorOf(ready2));
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void repeatedCleanBoundariesKeepGenerationsIndependent() {
        Scenario s = basicScenario();
        TestPlan tp = plan(
                s,
                List.of(
                        new LifecycleTask("compile"),
                        new LifecycleTask("clean"),
                        new LifecycleTask("compile"),
                        new LifecycleTask("clean"),
                        new LifecycleTask("compile")));

        for (int generation : List.of(0, 2, 4)) {
            BuildStep ready = singleStep(tp.plan, s.plugin, "ready", generation);
            BuildStep consumerRoot = generationRoot(tp.plan, s.app, generation);
            assertNotNull(consumerRoot, "missing consumer root for generation " + generation);
            assertTrue(
                    consumerRoot.isSuccessorOf(ready),
                    "consumer generation#" + generation + " must wait for plugin READY#" + generation);
            for (MavenProject project : tp.plan.getAllProjects().keySet()) {
                for (BuildStep step : tp.plan.steps(project).toList()) {
                    if (step.generation == generation && ("install".equals(step.name) || "deploy".equals(step.name))) {
                        assertTrue(step.skip.get(), project.getArtifactId() + " " + step.name + " must stay skipped");
                    }
                }
            }
        }
        BuildStep nice = singleStep(tp.plan, s.plugin, "ready", 2);
        assertFalse(nice.isSuccessorOf(generationRoot(tp.plan, s.app, 4)));
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void multipleReactorPluginsChainReadinessPerGeneration() {
        Scenario s = multiPluginScenario();
        TestPlan tp = plan(
                s, List.of(new LifecycleTask("compile"), new LifecycleTask("clean"), new LifecycleTask("compile")));

        BuildStep pluginAReady0 = singleStep(tp.plan, s.pluginA, "ready", 0);
        BuildStep pluginAReady2 = singleStep(tp.plan, s.pluginA, "ready", 2);
        BuildStep pluginBPlan = step(tp.plan, s.pluginB, PLAN, 0);
        BuildStep appPlan = step(tp.plan, s.app, PLAN, 0);
        assertTrue(pluginBPlan.isSuccessorOf(pluginAReady0), "plugin B PLAN must wait for plugin A READY#0");
        assertTrue(appPlan.isSuccessorOf(singleStep(tp.plan, s.pluginB, "ready", 0)));

        for (int generation : List.of(0, 2)) {
            BuildStep pluginAReady = generation == 0 ? pluginAReady0 : pluginAReady2;
            BuildStep pluginBRoot = generationRoot(tp.plan, s.pluginB, generation);
            BuildStep appRoot = generationRoot(tp.plan, s.app, generation);
            assertNotNull(pluginBRoot);
            assertNotNull(appRoot);
            assertTrue(
                    pluginBRoot.isSuccessorOf(pluginAReady),
                    "plugin B generation#" + generation + " must wait for plugin A READY of the same generation");
            assertTrue(
                    appRoot.isSuccessorOf(singleStep(tp.plan, s.pluginB, "ready", generation)),
                    "app generation#" + generation + " must wait for plugin B READY of the same generation");
        }

        for (BuildStep step : tp.plan.allSteps().toList()) {
            if ("install".equals(step.name) || "deploy".equals(step.name)) {
                assertTrue(step.skip.get(), "unrequested install/deploy must stay skipped");
            }
        }
        assertAcyclicAndClosed(tp.plan);
    }

    private static final class Scenario {
        MavenProject parent;
        MavenProject plugin;
        MavenProject pluginA;
        MavenProject pluginB;
        MavenProject app;
        MavenProject secondConsumer;
        MavenProject library;
        MavenProject library2;
        MavenProject independent;
        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
    }

    private static final class TestPlan {
        BuildPlan plan;
        BuildPlanExecutor.BuildContext context;
    }

    private static MavenProject project(String artifactId, String packaging) {
        MavenProject project = new MavenProject();
        project.setGroupId(GROUP);
        project.setArtifactId(artifactId);
        project.setVersion(VERSION);
        project.setPackaging(packaging);
        project.setCollectedProjects(List.of());
        return project;
    }

    private static Plugin reactorPlugin(String artifactId) {
        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId(artifactId);
        plugin.setVersion(VERSION);
        return plugin;
    }

    private static void addPlugin(MavenProject consumer) {
        addPlugin(consumer, PLUGIN_ARTIFACT);
    }

    private static void addPlugin(MavenProject consumer, String artifactId) {
        Build build = consumer.getModel().getBuild();
        if (build == null) {
            build = new Build();
            consumer.getModel().setBuild(build);
        }
        build.addPlugin(reactorPlugin(artifactId));
    }

    private static Scenario basicScenario() {
        Scenario s = new Scenario();
        s.parent = project("reactor-parent", "pom");
        s.plugin = project(PLUGIN_ARTIFACT, "maven-plugin");
        s.app = project("app", "jar");
        s.parent.setCollectedProjects(List.of(s.plugin, s.app));
        addPlugin(s.app);
        s.projects.put(s.parent, List.of());
        s.projects.put(s.plugin, List.of(s.parent));
        s.projects.put(s.app, List.of(s.parent, s.plugin));
        return s;
    }

    private static Scenario libraryScenario() {
        Scenario s = new Scenario();
        s.parent = project("reactor-parent", "pom");
        s.library2 = project("reactor-library-base", "jar");
        s.library = project("reactor-library", "jar");
        s.plugin = project(PLUGIN_ARTIFACT, "maven-plugin");
        s.app = project("app", "jar");
        s.parent.setCollectedProjects(List.of(s.library2, s.library, s.plugin, s.app));
        Dependency baseLibrary = new Dependency();
        baseLibrary.setGroupId(GROUP);
        baseLibrary.setArtifactId(s.library2.getArtifactId());
        baseLibrary.setVersion(VERSION);
        baseLibrary.setScope("compile");
        s.library.getModel().addDependency(baseLibrary);
        Dependency lib = new Dependency();
        lib.setGroupId(GROUP);
        lib.setArtifactId(s.library.getArtifactId());
        lib.setVersion(VERSION);
        lib.setScope("compile");
        s.plugin.getModel().addDependency(lib);
        addPlugin(s.app);
        s.projects.put(s.parent, List.of());
        s.projects.put(s.library2, List.of(s.parent));
        s.projects.put(s.library, List.of(s.parent, s.library2));
        s.projects.put(s.plugin, List.of(s.parent, s.library));
        s.projects.put(s.app, List.of(s.parent, s.plugin));
        return s;
    }

    private static Scenario multiPluginScenario() {
        Scenario s = new Scenario();
        s.parent = project("reactor-parent", "pom");
        s.pluginA = project("phase6-plugin-a", "maven-plugin");
        s.pluginB = project("phase6-plugin-b", "maven-plugin");
        s.app = project("app", "jar");
        s.parent.setCollectedProjects(List.of(s.pluginA, s.pluginB, s.app));
        addPlugin(s.pluginB, "phase6-plugin-a");
        addPlugin(s.app, "phase6-plugin-b");
        s.projects.put(s.parent, List.of());
        s.projects.put(s.pluginA, List.of(s.parent));
        s.projects.put(s.pluginB, List.of(s.parent, s.pluginA));
        s.projects.put(s.app, List.of(s.parent, s.pluginB));
        return s;
    }

    private static Scenario multiConsumerScenario() {
        Scenario s = basicScenario();
        s.secondConsumer = project("app2", "jar");
        s.independent = project("independent", "jar");
        s.parent.setCollectedProjects(List.of(s.plugin, s.app, s.secondConsumer, s.independent));
        addPlugin(s.secondConsumer);
        s.projects.put(s.secondConsumer, List.of(s.parent, s.plugin));
        s.projects.put(s.independent, List.of(s.parent));
        return s;
    }

    private static TestPlan plan(Scenario s, List<Task> tasks) {
        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                null, null, null, null, null, null, null, null, lifecycles, Collections.emptyList())
        .new BuildContext();
        BuildPlan plan = context.calculateMojoExecutions(s.projects, tasks);
        wrapStructuralSteps(plan);
        context.applyReactorPluginConstraints(plan);
        TestPlan tp = new TestPlan();
        tp.plan = plan;
        tp.context = context;
        return tp;
    }

    private static void wrapStructuralSteps(BuildPlan plan) {
        for (MavenProject project : plan.getAllProjects().keySet()) {
            BuildStep pplan = new BuildStep(PLAN, project, null);
            pplan.status.set(BuildStep.PLANNING);
            BuildStep setup = new BuildStep(SETUP, project, null);
            BuildStep teardown = new BuildStep(TEARDOWN, project, null);
            teardown.executeAfterUnchecked(setup);
            setup.executeAfterUnchecked(pplan);
            plan.steps(project).forEach(step -> {
                if (step.predecessors.stream().noneMatch(p -> p.project == project)) {
                    step.executeAfterUnchecked(setup);
                }
                if (step.successors.stream().noneMatch(p -> p.project == project)) {
                    teardown.executeAfterUnchecked(step);
                }
            });
            List.of(pplan, setup, teardown).forEach(step -> plan.addStep(project, step.name, step));
        }
    }

    private static BuildStep step(BuildPlan plan, MavenProject project, String name, int generation) {
        return plan.steps(project)
                .filter(step -> step.generation == generation && name.equals(step.name))
                .findFirst()
                .orElseThrow(() ->
                        new AssertionError("Missing step " + project.getArtifactId() + ":" + name + "#" + generation));
    }

    private static BuildStep singleStep(BuildPlan plan, MavenProject project, String name, int generation) {
        List<BuildStep> matches = plan.steps(project)
                .filter(step -> step.generation == generation && name.equals(step.name))
                .toList();
        assertEquals(1, matches.size(), "Expected one " + project.getArtifactId() + ":" + name + "#" + generation);
        return matches.get(0);
    }

    private static BuildStep generationRoot(BuildPlan plan, MavenProject project, int generation) {
        return plan.steps(project)
                .filter(step -> step.generation == generation && step.phase != null && !step.skip.get())
                .filter(step -> step.predecessors.stream()
                        .noneMatch(pred -> pred.project == project
                                && pred.generation == generation
                                && pred.phase != null
                                && !pred.skip.get()))
                .findFirst()
                .orElse(null);
    }

    private static void assertAcyclicAndClosed(BuildPlan plan) {
        List<BuildStep> all = plan.allSteps().toList();
        Set<BuildStep> present = new HashSet<>(all);
        for (BuildStep step : all) {
            for (BuildStep pred : step.predecessors) {
                assertTrue(present.contains(pred), "orphaned predecessor " + pred);
                assertTrue(pred.successors.contains(step), "asymmetric predecessor/successor: " + pred + " -> " + step);
            }
            for (BuildStep succ : step.successors) {
                assertTrue(present.contains(succ), "orphaned successor " + succ);
                assertTrue(
                        succ.predecessors.contains(step), "asymmetric successor/predecessor: " + step + " -> " + succ);
            }
        }
        Map<BuildStep, Integer> state = new LinkedHashMap<>();
        for (BuildStep step : all) {
            detectCycle(step, state, new ArrayList<>());
        }
    }

    private static void detectCycle(BuildStep step, Map<BuildStep, Integer> state, List<BuildStep> stack) {
        Integer current = state.get(step);
        if (current != null) {
            if (current == 1) {
                StringBuilder chain = new StringBuilder();
                for (BuildStep s : stack) {
                    chain.append(s.project.getArtifactId())
                            .append(':')
                            .append(s.name)
                            .append('#')
                            .append(s.generation)
                            .append(" -> ");
                }
                chain.append(step.project.getArtifactId())
                        .append(':')
                        .append(step.name)
                        .append('#')
                        .append(step.generation);
                throw new AssertionError("cycle in build plan: " + chain);
            }
            return;
        }
        state.put(step, 1);
        stack.add(step);
        for (BuildStep successor : step.successors) {
            detectCycle(successor, state, stack);
        }
        stack.remove(stack.size() - 1);
        state.put(step, 2);
    }
}
