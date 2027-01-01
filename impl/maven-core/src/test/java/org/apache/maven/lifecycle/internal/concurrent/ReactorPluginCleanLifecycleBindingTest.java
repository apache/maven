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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.internal.impl.DefaultLifecycleRegistry;
import org.apache.maven.lifecycle.internal.LifecycleTask;
import org.apache.maven.lifecycle.internal.Task;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.RepositorySystemSession;
import org.junit.jupiter.api.Test;

import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.PLAN;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.SETUP;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.TEARDOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Graph-level regressions for reactor plugin goals bound to pre-clean, clean and
 * post-clean lifecycle phases, plus no-future and exception scoping behavior.
 */
class ReactorPluginCleanLifecycleBindingTest {

    private static final String GROUP = "phase6.reactor";
    private static final String PLUGIN_ARTIFACT = "phase6-maven-plugin";
    private static final String VERSION = "1.0";

    @Test
    void compileBindingRetainsCleanBoundaryBarrier() throws Exception {
        Scenario s = basicScenario("compile");
        TestPlan tp = plan(s, List.of(task("compile"), task("clean"), task("compile")), false);

        BuildStep appAfterClean = singleStep(tp.plan, s.app, "after:clean", 1);
        BuildStep pluginBeforeAllNext = singleStep(tp.plan, s.plugin, "before:all", 2);
        assertTrue(
                hasEdge(appAfterClean, pluginBeforeAllNext),
                "compile-bound consumer keeps the clean barrier in the next generation");
        assertTrue(tp.plan.cleanBoundaryExceptions().isEmpty(), "no exception is needed for compile-bound goals");
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void cleanLifecycleBindingsWaitForPostCleanReadyAndElideOnlyCycleBarrier() throws Exception {
        for (String phase : List.of("pre-clean", "clean", "post-clean")) {
            Scenario s = basicScenario(phase);
            TestPlan tp = plan(s, List.of(task("compile"), task("clean"), task("compile")), true);

            String stepName =
                    switch (phase) {
                        case "pre-clean" -> "before:clean";
                        case "clean" -> "clean";
                        default -> "after:clean";
                    };
            BuildStep target = singleStep(tp.plan, s.app, stepName, 1);
            BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
            BuildStep appAfterClean = singleStep(tp.plan, s.app, "after:clean", 1);
            BuildStep pluginBeforeAllNext = singleStep(tp.plan, s.plugin, "before:all", 2);
            BuildStep parentBeforeAllNext = singleStep(tp.plan, s.parent, "before:all", 2);

            assertEquals(1, target.executions().count(), phase + " goal must be bound to generation 1");
            assertTrue(target.isSuccessorOf(ready2), phase + " goal must wait for post-clean READY#2");
            assertFalse(
                    hasEdge(appAfterClean, pluginBeforeAllNext),
                    phase + " goal must remove only the barrier that closes the required-readiness cycle");
            assertFalse(hasEdge(appAfterClean, parentBeforeAllNext));
            assertEquals(
                    List.of(edgeId(appAfterClean, pluginBeforeAllNext), edgeId(appAfterClean, parentBeforeAllNext)),
                    tp.plan.cleanBoundaryExceptions(),
                    phase + " exceptions must be limited to the exact cycle barriers");
            assertFalse(
                    singleStep(tp.plan, s.plugin, "clean", 1).isSuccessorOf(target),
                    "plugin clean is not deferred when a post-clean READY rebuild exists");
            assertAcyclicAndClosed(tp.plan);
        }
    }

    @Test
    void leadingCleanPlanBindingElidesRequiredBarrierAndBindsAfterPostCleanReady() throws Exception {
        for (String binding : List.of("compile", "clean")) {
            Scenario s = basicScenario(binding);
            TestPlan tp = plan(s, List.of(task("clean"), task("package")), true);

            BuildStep appPlan = step(tp.plan, s.app, PLAN, 0);
            BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
            BuildStep appAfterClean = singleStep(tp.plan, s.app, "after:clean", 1);
            BuildStep pluginBeforeAllNext = singleStep(tp.plan, s.plugin, "before:all", 2);
            BuildStep parentBeforeAllNext = singleStep(tp.plan, s.parent, "before:all", 2);

            assertTrue(appPlan.isSuccessorOf(ready2), binding + ": shared PLAN must bind after earliest READY#2");
            assertFalse(
                    hasEdge(appAfterClean, pluginBeforeAllNext),
                    binding + ": shared PLAN binding requires removing the clean barrier");
            assertEquals(
                    List.of(edgeId(appAfterClean, pluginBeforeAllNext), edgeId(appAfterClean, parentBeforeAllNext)),
                    tp.plan.cleanBoundaryExceptions());
            assertAcyclicAndClosed(tp.plan);
        }
    }

    @Test
    void trailingCleanUsesLatestReadyAndDefersPluginCleanup() throws Exception {
        Scenario s = basicScenario("clean");
        TestPlan tp = plan(s, List.of(task("compile"), task("clean")), true);

        BuildStep appClean = singleStep(tp.plan, s.app, "clean", 1);
        BuildStep ready0 = singleStep(tp.plan, s.plugin, "ready", 0);
        BuildStep pluginClean1 = singleStep(tp.plan, s.plugin, "clean", 1);

        assertEquals(1, appClean.executions().count());
        assertTrue(appClean.isSuccessorOf(ready0), "trailing clean goal uses the latest in-session READY artifact");
        assertTrue(hasEdge(appClean, pluginClean1), "plugin cleanup must wait until the consumer goal finishes");
        assertTrue(
                pluginClean1.generationPredecessors.contains(appClean),
                "cleanup deferral must preserve failure isolation across projects");
        assertTrue(tp.plan.cleanBoundaryExceptions().isEmpty());
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void trailingCleanAfterRebuildUsesRecentReadyAndDefersLaterClean() throws Exception {
        Scenario s = basicScenario("clean");
        TestPlan tp = plan(s, List.of(task("compile"), task("clean"), task("package"), task("clean")), true);

        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        BuildStep appClean1 = singleStep(tp.plan, s.app, "clean", 1);
        BuildStep appClean3 = singleStep(tp.plan, s.app, "clean", 3);
        BuildStep pluginClean3 = singleStep(tp.plan, s.plugin, "clean", 3);
        BuildStep appAfterClean1 = singleStep(tp.plan, s.app, "after:clean", 1);
        BuildStep pluginBeforeAll2 = singleStep(tp.plan, s.plugin, "before:all", 2);

        assertTrue(appClean1.isSuccessorOf(ready2), "intermediate clean goal waits for its post-clean rebuild");
        assertTrue(appClean3.isSuccessorOf(ready2), "trailing clean goal uses the latest READY artifact");
        assertTrue(hasEdge(appClean3, pluginClean3), "later plugin cleanup is deferred until the trailing goal ends");
        assertEquals(
                List.of(
                        edgeId(appAfterClean1, pluginBeforeAll2),
                        edgeId(appAfterClean1, singleStep(tp.plan, s.parent, "before:all", 2))),
                tp.plan.cleanBoundaryExceptions());
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void consecutiveCleanBoundariesWaitForSamePostCleanReady() throws Exception {
        Scenario s = basicScenario("clean");
        TestPlan tp = plan(s, List.of(task("clean"), task("clean"), task("compile")), true);

        BuildStep ready3 = singleStep(tp.plan, s.plugin, "ready", 3);
        BuildStep appClean1 = singleStep(tp.plan, s.app, "clean", 1);
        BuildStep appClean2 = singleStep(tp.plan, s.app, "clean", 2);

        BuildStep appAfterClean1 = singleStep(tp.plan, s.app, "after:clean", 1);
        BuildStep appAfterClean2 = singleStep(tp.plan, s.app, "after:clean", 2);
        BuildStep pluginBeforeClean2 = singleStep(tp.plan, s.plugin, "before:clean", 2);
        BuildStep pluginBeforeAll3 = singleStep(tp.plan, s.plugin, "before:all", 3);

        assertTrue(appClean1.isSuccessorOf(ready3), "first consecutive clean goal waits for post-clean READY#3");
        assertTrue(appClean2.isSuccessorOf(ready3), "second consecutive clean goal waits for post-clean READY#3");
        assertFalse(
                hasEdge(appAfterClean1, pluginBeforeClean2),
                "clean block barrier between clean generations is elided only on the readiness cycle");
        assertFalse(
                hasEdge(appAfterClean2, pluginBeforeAll3), "post-clean barrier is elided only on the readiness cycle");
        assertEquals(4, tp.plan.cleanBoundaryExceptions().size());
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void leadingCleanWithoutAnyReadyFallsBackToPluginCleanOrdering() throws Exception {
        Scenario s = basicScenario("clean");
        TestPlan tp = plan(s, List.of(task("clean")), true);

        BuildStep appClean1 = singleStep(tp.plan, s.app, "clean", 1);
        BuildStep pluginClean1 = singleStep(tp.plan, s.plugin, "clean", 1);

        assertEquals(1, appClean1.executions().count());
        assertTrue(hasEdge(pluginClean1, appClean1), "without an in-session artifact, plugin cleanup runs first");
        assertTrue(tp.plan.cleanBoundaryExceptions().isEmpty());
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void explicitPhaseWithoutActiveStepDoesNotResolvePluginDescriptor() throws Exception {
        List<String[]> inactive = List.of(
                new String[] {"compile", "clean"},
                new String[] {"compile", "pre-clean"},
                new String[] {"compile", "post-clean"},
                new String[] {"compile", "initialize"},
                new String[] {"clean", "pre-clean"},
                new String[] {"clean", "initialize"},
                new String[] {"pre-clean", "initialize"},
                new String[] {"post-clean", "initialize"});
        for (String[] pair : inactive) {
            String goal = pair[0];
            String command = pair[1];
            Scenario s = basicScenario(goal);
            MavenPluginManager pluginManager = mock(MavenPluginManager.class);
            when(pluginManager.getMojoDescriptor(any(), anyString(), anyList(), any()))
                    .thenThrow(
                            new AssertionError("inactive explicit phase must not resolve " + goal + " on " + command));
            TestPlan tp = plan(s, List.of(task(command)), true, pluginManager);
            assertTrue(
                    tp.plan
                            .steps(s.app)
                            .flatMap(BuildStep::executions)
                            .findAny()
                            .isEmpty(),
                    goal + " bound goal must not be attached for " + command);
            assertAcyclicAndClosed(tp.plan);
        }
    }

    @Test
    void multipleConsumersElideOnlyTheirOwnBarriers() throws Exception {
        Scenario s = multiConsumerScenario("clean");
        TestPlan tp = plan(s, List.of(task("compile"), task("clean"), task("compile")), true);

        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        BuildStep pluginBeforeAllNext = singleStep(tp.plan, s.plugin, "before:all", 2);
        BuildStep parentBeforeAllNext = singleStep(tp.plan, s.parent, "before:all", 2);
        for (MavenProject consumer : List.of(s.app, s.secondConsumer)) {
            BuildStep clean = singleStep(tp.plan, consumer, "clean", 1);
            BuildStep afterClean = singleStep(tp.plan, consumer, "after:clean", 1);
            assertTrue(clean.isSuccessorOf(ready2), consumer.getArtifactId() + " clean goal waits for READY#2");
            assertFalse(hasEdge(afterClean, pluginBeforeAllNext), consumer.getArtifactId() + " barrier removed");
            assertFalse(hasEdge(afterClean, parentBeforeAllNext));
        }
        assertEquals(
                List.of(
                        edgeId(singleStep(tp.plan, s.app, "after:clean", 1), pluginBeforeAllNext),
                        edgeId(singleStep(tp.plan, s.app, "after:clean", 1), parentBeforeAllNext),
                        edgeId(singleStep(tp.plan, s.secondConsumer, "after:clean", 1), pluginBeforeAllNext),
                        edgeId(singleStep(tp.plan, s.secondConsumer, "after:clean", 1), parentBeforeAllNext)),
                tp.plan.cleanBoundaryExceptions());
        BuildStep independentAfterAll = singleStep(tp.plan, s.independent, "after:all", 2);
        assertFalse(independentAfterAll.isSuccessorOf(ready2), "independent module stays ungated");
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void transitivePluginBuildProjectsKeepTheirBarriersUnlessOnCycle() throws Exception {
        Scenario s = libraryScenario("clean");
        TestPlan tp = plan(s, List.of(task("compile"), task("clean"), task("compile")), true);

        BuildStep ready2 = singleStep(tp.plan, s.plugin, "ready", 2);
        BuildStep appAfterClean = singleStep(tp.plan, s.app, "after:clean", 1);
        assertTrue(singleStep(tp.plan, s.app, "clean", 1).isSuccessorOf(ready2));
        assertFalse(hasEdge(appAfterClean, singleStep(tp.plan, s.plugin, "before:all", 2)));
        assertFalse(hasEdge(appAfterClean, singleStep(tp.plan, s.library, "before:all", 2)));
        assertFalse(hasEdge(appAfterClean, singleStep(tp.plan, s.library2, "before:all", 2)));
        assertFalse(hasEdge(appAfterClean, singleStep(tp.plan, s.parent, "before:all", 2)));
        assertEquals(4, tp.plan.cleanBoundaryExceptions().size());
        assertTrue(
                hasEdge(
                        singleStep(tp.plan, s.plugin, "after:clean", 1),
                        singleStep(tp.plan, s.plugin, "before:all", 2)),
                "same-project clean ordering is never elided");
        assertAcyclicAndClosed(tp.plan);
    }

    @Test
    void unbreakableCyclicReadinessDependencyThrowsInsteadOfSilentDrop() {
        MavenProject project = scenarioProject("app", "jar");
        BuildPlan plan = new BuildPlan(Map.of(project, List.of()));
        BuildStep first = new BuildStep("first", project, null);
        BuildStep second = new BuildStep("second", project, null);
        plan.addStep(project, "first", first);
        plan.addStep(project, "second", second);
        second.executeAfterUnchecked(first);
        assertThrows(
                IllegalStateException.class,
                () -> plan.enforceReactorPluginOrdering(first, second, project, false, null));
        assertThrows(
                IllegalStateException.class,
                () -> plan.enforceReactorPluginOrdering(first, second, project, true, null));
        assertFalse(hasEdge(second, first), "the planner must not add a cyclic edge");
    }

    @Test
    void cleanupDeferralIsFailureIsolatedAcrossProjects() {
        Scenario s = basicScenario("clean");
        BuildPlan plan = new BuildPlan(s.projects);
        BuildStep consumerGoal = new BuildStep("clean", s.app, null, 1);
        BuildStep pluginCleanup = new BuildStep("clean", s.plugin, null, 1);
        plan.addStep(s.app, "clean", consumerGoal);
        plan.addStep(s.plugin, "clean", pluginCleanup);
        plan.enforceReactorPluginCleanupOrdering(pluginCleanup, consumerGoal, s.app, new ArrayDeque<>());
        assertFalse(plan.isCleanBoundaryExceptionCandidate(consumerGoal, pluginCleanup));
        assertTrue(pluginCleanup.generationPredecessors.contains(consumerGoal));
        consumerGoal.status.set(BuildStep.FAILED);
        consumerGoal.notifySuccessors(new ArrayDeque<>());
        assertFalse(
                pluginCleanup.predecessorFailed.get(),
                "a failed consumer clean goal must not suppress unrelated plugin cleanup");
    }

    private record TestPlan(BuildPlan plan) {}

    private static final class Scenario {
        MavenProject parent;
        MavenProject plugin;
        MavenProject app;
        MavenProject secondConsumer;
        MavenProject independent;
        MavenProject library;
        MavenProject library2;
        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        Map<MavenProject, String> bindingPhases = new LinkedHashMap<>();
    }

    private static Scenario basicScenario(String bindingPhase) {
        Scenario s = new Scenario();
        s.parent = scenarioProject("reactor-parent", "pom");
        s.plugin = scenarioProject(PLUGIN_ARTIFACT, "maven-plugin");
        s.app = scenarioProject("app", "jar");
        s.parent.setCollectedProjects(List.of(s.plugin, s.app));
        addPlugin(s.app, bindingPhase);
        s.projects.put(s.parent, List.of());
        s.projects.put(s.plugin, List.of(s.parent));
        s.projects.put(s.app, List.of(s.parent, s.plugin));
        s.bindingPhases.put(s.app, bindingPhase);
        return s;
    }

    private static Scenario multiConsumerScenario(String bindingPhase) {
        Scenario s = basicScenario(bindingPhase);
        s.secondConsumer = scenarioProject("app2", "jar");
        s.independent = scenarioProject("independent", "jar");
        s.parent.setCollectedProjects(List.of(s.plugin, s.app, s.secondConsumer, s.independent));
        addPlugin(s.secondConsumer, bindingPhase);
        s.projects.put(s.secondConsumer, List.of(s.parent, s.plugin));
        s.projects.put(s.independent, List.of(s.parent));
        s.bindingPhases.put(s.secondConsumer, bindingPhase);
        return s;
    }

    private static Scenario libraryScenario(String bindingPhase) {
        Scenario s = new Scenario();
        s.parent = scenarioProject("reactor-parent", "pom");
        s.library2 = scenarioProject("reactor-library-base", "jar");
        s.library = scenarioProject("reactor-library", "jar");
        s.plugin = scenarioProject(PLUGIN_ARTIFACT, "maven-plugin");
        s.app = scenarioProject("app", "jar");
        s.parent.setCollectedProjects(List.of(s.library2, s.library, s.plugin, s.app));
        addDependency(s.library, s.library2);
        addDependency(s.plugin, s.library);
        addPlugin(s.app, bindingPhase);
        s.projects.put(s.parent, List.of());
        s.projects.put(s.library2, List.of(s.parent));
        s.projects.put(s.library, List.of(s.parent, s.library2));
        s.projects.put(s.plugin, List.of(s.parent, s.library));
        s.projects.put(s.app, List.of(s.parent, s.plugin));
        s.bindingPhases.put(s.app, bindingPhase);
        return s;
    }

    private static MavenProject scenarioProject(String artifactId, String packaging) {
        MavenProject project = new MavenProject();
        project.setGroupId(GROUP);
        project.setArtifactId(artifactId);
        project.setVersion(VERSION);
        project.setPackaging(packaging);
        project.setCollectedProjects(List.of());
        return project;
    }

    private static void addDependency(MavenProject project, MavenProject upstream) {
        Dependency dependency = new Dependency();
        dependency.setGroupId(GROUP);
        dependency.setArtifactId(upstream.getArtifactId());
        dependency.setVersion(VERSION);
        dependency.setScope("compile");
        project.getModel().addDependency(dependency);
    }

    private static void addPlugin(MavenProject consumer, String bindingPhase) {
        Build build = consumer.getModel().getBuild();
        if (build == null) {
            build = new Build();
            consumer.getModel().setBuild(build);
        }
        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId(PLUGIN_ARTIFACT);
        plugin.setVersion(VERSION);
        PluginExecution execution = new PluginExecution();
        execution.setId("bind-audit-mark");
        execution.setPhase(bindingPhase);
        execution.addGoal("mark");
        plugin.addExecution(execution);
        build.addPlugin(plugin);
    }

    private static Task task(String phase) {
        return new LifecycleTask(phase);
    }

    private static TestPlan plan(Scenario s, List<Task> tasks, boolean bindMojos) throws Exception {
        MavenPluginManager pluginManager = mock(MavenPluginManager.class);
        when(pluginManager.getMojoDescriptor(any(), anyString(), anyList(), any()))
                .thenReturn(descriptor());
        return plan(s, tasks, bindMojos, pluginManager);
    }

    private static TestPlan plan(Scenario s, List<Task> tasks, boolean bindMojos, MavenPluginManager pluginManager)
            throws Exception {
        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        MavenPluginManager pm = pluginManager != null ? pluginManager : mock(MavenPluginManager.class);
        MavenSession session = mock(MavenSession.class);
        when(session.getRepositorySession()).thenReturn(mock(RepositorySystemSession.class));
        BuildPlanExecutor.BuildContext context =
                new BuildPlanExecutor(null, null, null, null, null, null, pm, null, lifecycles, Collections.emptyList())
                .new BuildContext(session);
        BuildPlan plan = context.calculateMojoExecutions(s.projects, tasks);
        wrapStructuralSteps(plan);
        context.plan = plan;
        context.applyReactorPluginConstraints(plan);
        if (bindMojos) {
            for (MavenProject project : plan.getAllProjects().keySet()) {
                if (s.bindingPhases.containsKey(project)) {
                    context.bindProjectMojos(project);
                }
            }
        }
        return new TestPlan(plan);
    }

    private static MojoDescriptor descriptor() {
        PluginDescriptor pluginDescriptor = new PluginDescriptor();
        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId(PLUGIN_ARTIFACT);
        plugin.setVersion(VERSION);
        pluginDescriptor.setPlugin(plugin);
        org.apache.maven.api.plugin.descriptor.MojoDescriptor v4 =
                org.apache.maven.api.plugin.descriptor.MojoDescriptor.newBuilder()
                        .goal("mark")
                        .phase("compile")
                        .build();
        return new MojoDescriptor(pluginDescriptor, v4);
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

    private static boolean hasEdge(BuildStep before, BuildStep after) {
        return after.predecessors.contains(before) && before.successors.contains(after);
    }

    private static String edgeId(BuildStep from, BuildStep to) {
        return from.stepId() + " -> " + to.stepId();
    }

    private static void assertAcyclicAndClosed(BuildPlan plan) {
        List<BuildStep> all = plan.allSteps().toList();
        Set<BuildStep> present = new HashSet<>(all);
        for (BuildStep step : all) {
            assertTrue(present.contains(step), "missing step in graph");
            for (BuildStep pred : step.predecessors) {
                assertTrue(present.contains(pred), "orphaned predecessor " + pred);
                assertTrue(pred.successors.contains(step), "asymmetric predecessor/successor");
            }
            for (BuildStep succ : step.successors) {
                assertTrue(present.contains(succ), "orphaned successor " + succ);
                assertTrue(succ.predecessors.contains(step), "asymmetric successor/predecessor");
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
