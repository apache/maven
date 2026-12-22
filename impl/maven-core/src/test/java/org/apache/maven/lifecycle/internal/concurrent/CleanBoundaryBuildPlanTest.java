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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.internal.impl.DefaultLifecycleRegistry;
import org.apache.maven.lifecycle.internal.GoalTask;
import org.apache.maven.lifecycle.internal.LifecycleTask;
import org.apache.maven.lifecycle.internal.MojoDescriptorCreator;
import org.apache.maven.lifecycle.internal.Task;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Regression tests for gh-14383: concurrent build-plan composition must keep
 * repeated lifecycle steps and their ordering across explicit clean boundaries,
 * while preserving intentional deduplication of monotonic overlapping phases.
 */
class CleanBoundaryBuildPlanTest {

    @Test
    void compileCleanCompileRetainsSecondCompilationAfterClean() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("compile"), task("clean"), task("compile"));

        List<BuildStep> compiles = activeSteps(plan, project, "compile");
        assertEquals(2, compiles.size(), "both compile lifecycle tasks must remain active");
        BuildStep clean = singleActive(plan, project, "clean");

        List<BuildStep> before =
                compiles.stream().filter(c -> clean.isSuccessorOf(c)).toList();
        List<BuildStep> after =
                compiles.stream().filter(c -> c.isSuccessorOf(clean)).toList();
        assertEquals(1, before.size(), "one compile must precede clean");
        assertEquals(1, after.size(), "one compile must follow clean");
        assertNotEquals(before.get(0), after.get(0), "compilations across clean must have distinct identities");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void cleanCompileCleanRetainsBothCleanOccurrences() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("clean"), task("compile"), task("clean"));

        List<BuildStep> cleans = activeSteps(plan, project, "clean");
        assertEquals(2, cleans.size(), "two clean lifecycle tasks must both execute");
        BuildStep compile = singleActive(plan, project, "compile");

        BuildStep firstClean = cleans.stream()
                .filter(c -> compile.isSuccessorOf(c))
                .findFirst()
                .orElseThrow();
        BuildStep lastClean = cleans.stream()
                .filter(c -> c.isSuccessorOf(compile))
                .findFirst()
                .orElseThrow();
        assertNotEquals(firstClean, lastClean);
        assertFalse(firstClean.isSuccessorOf(compile), "clean must not depend on later compile");
        assertFalse(compile.isSuccessorOf(lastClean), "compile must not depend on trailing clean");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void multipleCleanBoundariesPreserveAlternatingExecutionOrder() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(
                projects(project), task("compile"), task("clean"), task("compile"), task("clean"), task("compile"));

        List<BuildStep> compiles = activeSteps(plan, project, "compile");
        List<BuildStep> cleans = activeSteps(plan, project, "clean");
        assertEquals(3, compiles.size(), "all three compile occurrences must be retained");
        assertEquals(2, cleans.size(), "both clean occurrences must be retained");

        for (int cleanIndex = 0; cleanIndex < cleans.size(); cleanIndex++) {
            BuildStep clean = cleans.get(cleanIndex);
            long precedingCompiles =
                    compiles.stream().filter(c -> clean.isSuccessorOf(c)).count();
            long followingCompiles =
                    compiles.stream().filter(c -> c.isSuccessorOf(clean)).count();
            assertEquals(cleanIndex + 1L, precedingCompiles, "number of compiles before clean " + cleanIndex);
            assertEquals(2L - cleanIndex, followingCompiles, "number of compiles after clean " + cleanIndex);
        }
        assertAcyclicAndClosed(plan);
    }

    @Test
    void testCleanTestRetainsSecondTestPhaseAfterClean() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("test"), task("clean"), task("test"));

        List<BuildStep> tests = activeSteps(plan, project, "test");
        assertEquals(2, tests.size(), "both test lifecycle occurrences must remain active");
        BuildStep clean = singleActive(plan, project, "clean");
        assertEquals(1, tests.stream().filter(t -> clean.isSuccessorOf(t)).count());
        assertEquals(1, tests.stream().filter(t -> t.isSuccessorOf(clean)).count());
        assertAcyclicAndClosed(plan);
    }

    @Test
    void testCleanSiteOrdersSiteAfterClean() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("test"), task("clean"), task("site"));

        BuildStep test = singleActive(plan, project, "test");
        BuildStep clean = singleActive(plan, project, "clean");
        BuildStep site = singleActive(plan, project, "site");

        assertTrue(clean.isSuccessorOf(test), "clean must run after the preceding test task");
        assertTrue(site.isSuccessorOf(clean), "site must run after clean instead of racing as a sibling");
        assertFalse(clean.isSuccessorOf(site), "site must not be ordered before clean");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void packageCleanPackageRetainsSecondPackage() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("package"), task("clean"), task("package"));

        List<BuildStep> packages = activeSteps(plan, project, "package");
        assertEquals(2, packages.size(), "both package occurrences must remain active");
        BuildStep clean = singleActive(plan, project, "clean");
        assertEquals(1, packages.stream().filter(p -> clean.isSuccessorOf(p)).count());
        assertEquals(1, packages.stream().filter(p -> p.isSuccessorOf(clean)).count());
        assertAcyclicAndClosed(plan);
    }

    @Test
    void verifyCleanVerifyRetainsSecondVerify() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("verify"), task("clean"), task("verify"));

        List<BuildStep> verifies = activeSteps(plan, project, "verify");
        assertEquals(2, verifies.size(), "both verify occurrences must remain active");
        BuildStep clean = singleActive(plan, project, "clean");
        assertEquals(1, verifies.stream().filter(v -> clean.isSuccessorOf(v)).count());
        assertEquals(1, verifies.stream().filter(v -> v.isSuccessorOf(clean)).count());
        assertAcyclicAndClosed(plan);
    }

    @Test
    void compileCleanTestRecompilesAfterClean() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("compile"), task("clean"), task("test"));

        List<BuildStep> compiles = activeSteps(plan, project, "compile");
        assertEquals(2, compiles.size(), "test after clean must recompile instead of reusing pre-clean compile");
        BuildStep clean = singleActive(plan, project, "clean");
        assertEquals(1, compiles.stream().filter(c -> clean.isSuccessorOf(c)).count());
        assertEquals(1, compiles.stream().filter(c -> c.isSuccessorOf(clean)).count());
        assertAcyclicAndClosed(plan);
    }

    @Test
    void multipleProjectsRetainIndependentCleanBoundaries() {
        MavenProject first = project("first");
        MavenProject second = project("second");
        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        projects.put(first, List.of());
        projects.put(second, List.of());
        BuildPlan plan = planFor(projects, task("compile"), task("clean"), task("compile"));

        for (MavenProject project : List.of(first, second)) {
            List<BuildStep> compiles = activeSteps(plan, project, "compile");
            assertEquals(2, compiles.size(), project.getArtifactId() + " must retain both compile occurrences");
            BuildStep clean = singleActive(plan, project, "clean");
            assertEquals(
                    1, compiles.stream().filter(c -> clean.isSuccessorOf(c)).count());
            assertEquals(
                    1, compiles.stream().filter(c -> c.isSuccessorOf(clean)).count());
        }
        assertAcyclicAndClosed(plan);
    }

    @Test
    void independentProjectsKeepCleanBoundariesParallel() {
        MavenProject first = project("first");
        MavenProject second = project("second");
        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        projects.put(first, List.of());
        projects.put(second, List.of());
        BuildPlan plan = planFor(projects, task("compile"), task("clean"), task("compile"));

        BuildStep firstClean = singleActive(plan, first, "clean");
        List<BuildStep> secondCompiles = activeSteps(plan, second, "compile");
        assertEquals(2, secondCompiles.size());
        BuildStep secondBeforeClean = secondCompiles.stream()
                .filter(compile -> firstClean.isSuccessorOf(compile) || compile.isSuccessorOf(firstClean))
                .findFirst()
                .orElse(null);
        assertNull(secondBeforeClean, "unrelated reactor modules must not acquire a global clean barrier");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void goalBetweenCleanAndCompileIsOrderedAsPartOfNewGeneration() throws Exception {
        MavenProject project = project("app");
        MojoDescriptor other = descriptor("org.apache.maven.plugins", "maven-compiler-plugin", "compile");
        MojoDescriptorCreator creator = mock(MojoDescriptorCreator.class);
        when(creator.getMojoDescriptor(anyString(), nullable(MavenSession.class), any(MavenProject.class)))
                .thenReturn(other);
        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                null, null, null, null, null, null, null, creator, lifecycles, Collections.emptyList())
        .new BuildContext();
        BuildPlan plan = context.calculateMojoExecutions(
                projects(project),
                List.of(
                        new LifecycleTask("compile"),
                        new LifecycleTask("clean"),
                        new GoalTask("compiler:compile"),
                        new LifecycleTask("compile")));

        List<BuildStep> compiles = activeSteps(plan, project, "compile");
        assertEquals(2, compiles.size());
        BuildStep clean = singleActive(plan, project, "clean");
        BuildStep goal = plan.steps(project)
                .filter(s -> !s.skip.get() && s.phase == null && "compiler:compile".equals(s.name))
                .findFirst()
                .orElseThrow();
        assertTrue(goal.isSuccessorOf(clean), "goal after clean must wait for clean");
        assertEquals(
                1,
                compiles.stream()
                        .filter(c -> c.isSuccessorOf(clean) && c.isSuccessorOf(goal))
                        .count(),
                "post-clean compile must follow clean and the intervening goal");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void dependentModuleBoundaryWaitsForDownstreamPreviousGeneration() {
        MavenProject upstream = project("upstream");
        MavenProject downstream = project("downstream");
        Dependency dependency = new Dependency();
        dependency.setGroupId("test");
        dependency.setArtifactId("upstream");
        dependency.setVersion("1");
        downstream.getDependencies().add(dependency);
        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        projects.put(upstream, List.of());
        projects.put(downstream, List.of(upstream));
        BuildPlan plan = planFor(projects, task("compile"), task("clean"), task("compile"));

        List<BuildStep> cleans = activeSteps(plan, upstream, "clean");
        assertEquals(1, cleans.size());
        BuildStep clean = cleans.get(0);
        List<BuildStep> downstreamCompiles = activeSteps(plan, downstream, "compile");
        assertEquals(2, downstreamCompiles.size());
        assertEquals(
                1,
                downstreamCompiles.stream()
                        .filter(compile -> clean.isSuccessorOf(compile))
                        .count(),
                "upstream clean must wait for the downstream previous-generation compile");
        assertEquals(
                1,
                downstreamCompiles.stream()
                        .filter(compile -> compile.isSuccessorOf(clean))
                        .count(),
                "downstream post-clean compile must wait for upstream clean/rebuild");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void transitiveDownstreamModuleBlocksBoundaryBeforeRebuild() {
        MavenProject first = project("first");
        MavenProject second = project("second");
        MavenProject third = project("third");
        Dependency secondDep = new Dependency();
        secondDep.setGroupId("test");
        secondDep.setArtifactId("first");
        secondDep.setVersion("1");
        second.getDependencies().add(secondDep);
        Dependency thirdDep = new Dependency();
        thirdDep.setGroupId("test");
        thirdDep.setArtifactId("second");
        thirdDep.setVersion("1");
        third.getDependencies().add(thirdDep);
        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        projects.put(first, List.of());
        projects.put(second, List.of(first));
        projects.put(third, List.of(second));
        BuildPlan plan = planFor(projects, task("compile"), task("clean"), task("compile"));

        BuildStep firstClean = singleActive(plan, first, "clean");
        List<BuildStep> thirdCompiles = activeSteps(plan, third, "compile");
        assertEquals(2, thirdCompiles.size());
        assertEquals(
                1,
                thirdCompiles.stream()
                        .filter(compile -> firstClean.isSuccessorOf(compile))
                        .count(),
                "transitive downstream previous-generation compile must finish before upstream clean");
        assertAcyclicAndClosed(plan);
    }

    @Test
    void explicitCleanGoalVariantsUseResolvedIdentity() throws Exception {
        MojoDescriptor clean = descriptor("org.apache.maven.plugins", "maven-clean-plugin", "clean");
        for (String cleanGoal : List.of(
                "clean:clean",
                "org.apache.maven.plugins:maven-clean-plugin:3.5.0:clean",
                "org.apache.maven.plugins:maven-clean-plugin:3.5.0:clean@wipe")) {
            MavenProject project = project("app");
            MojoDescriptorCreator creator = mock(MojoDescriptorCreator.class);
            when(creator.getMojoDescriptor(anyString(), nullable(MavenSession.class), any(MavenProject.class)))
                    .thenReturn(clean);
            DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
            BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                    null, null, null, null, null, null, null, creator, lifecycles, Collections.emptyList())
            .new BuildContext();
            BuildPlan plan = context.calculateMojoExecutions(
                    projects(project),
                    List.of(new LifecycleTask("compile"), new GoalTask(cleanGoal), new LifecycleTask("compile")));
            List<BuildStep> compiles = activeSteps(plan, project, "compile");
            assertEquals(2, compiles.size(), "clean goal variant must act as boundary: " + cleanGoal);
            BuildStep cleanGoalStep = plan.steps(project)
                    .filter(s -> !s.skip.get() && s.phase == null && cleanGoal.equals(s.name))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("clean goal step not found: " + cleanGoal));
            assertEquals(
                    1,
                    compiles.stream()
                            .filter(c -> cleanGoalStep.isSuccessorOf(c))
                            .count());
            assertEquals(
                    1,
                    compiles.stream()
                            .filter(c -> c.isSuccessorOf(cleanGoalStep))
                            .count());
            assertAcyclicAndClosed(plan);
        }
    }

    @Test
    void nonCleanGoalIsNotTreatedAsInvalidationBoundary() throws Exception {
        MavenProject project = project("app");
        MojoDescriptor other = descriptor("org.apache.maven.plugins", "maven-compiler-plugin", "compile");
        MojoDescriptorCreator creator = mock(MojoDescriptorCreator.class);
        when(creator.getMojoDescriptor(anyString(), nullable(MavenSession.class), any(MavenProject.class)))
                .thenReturn(other);
        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                null, null, null, null, null, null, null, creator, lifecycles, Collections.emptyList())
        .new BuildContext();
        BuildPlan plan = context.calculateMojoExecutions(
                projects(project),
                List.of(new LifecycleTask("compile"), new GoalTask("compiler:compile"), new LifecycleTask("compile")));

        singleActive(plan, project, "compile");
        assertTrue(plan.steps(project)
                .anyMatch(s -> !s.skip.get() && s.phase == null && "compiler:compile".equals(s.name)));
        assertAcyclicAndClosed(plan);
    }

    @Test
    void explicitCleanGoalIsRecognizedByResolvedPluginAndGoalIdentity() throws Exception {
        MavenProject project = project("app");
        MojoDescriptor clean = descriptor("org.apache.maven.plugins", "maven-clean-plugin", "clean");
        MojoDescriptorCreator creator = mock(MojoDescriptorCreator.class);
        when(creator.getMojoDescriptor(anyString(), nullable(MavenSession.class), any(MavenProject.class)))
                .thenReturn(clean);

        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                null, null, null, null, null, null, null, creator, lifecycles, Collections.emptyList())
        .new BuildContext();
        BuildPlan plan = context.calculateMojoExecutions(
                projects(project),
                List.of(new LifecycleTask("compile"), new GoalTask("clean:clean"), new LifecycleTask("compile")));

        List<BuildStep> compiles = activeSteps(plan, project, "compile");
        assertEquals(2, compiles.size(), "both compiles around explicit clean goal must remain active");
        BuildStep cleanGoal = plan.steps(project)
                .filter(s -> !s.skip.get() && s.phase == null && "clean:clean".equals(s.name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("explicit clean goal step not found"));
        assertEquals(
                1, compiles.stream().filter(c -> cleanGoal.isSuccessorOf(c)).count());
        assertEquals(
                1, compiles.stream().filter(c -> c.isSuccessorOf(cleanGoal)).count());
        assertAcyclicAndClosed(plan);
    }

    @Test
    void cleanThenCompileOrdersCompileAfterClean() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("clean"), task("compile"));

        BuildStep clean = singleActive(plan, project, "clean");
        BuildStep compile = singleActive(plan, project, "compile");
        assertTrue(compile.isSuccessorOf(clean));
        assertFalse(clean.isSuccessorOf(compile));
        assertAcyclicAndClosed(plan);
    }

    @Test
    void compileThenCleanOrdersCleanAfterCompile() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("compile"), task("clean"));

        BuildStep compile = singleActive(plan, project, "compile");
        BuildStep clean = singleActive(plan, project, "clean");
        assertTrue(clean.isSuccessorOf(compile));
        assertFalse(compile.isSuccessorOf(clean));
        assertAcyclicAndClosed(plan);
    }

    @Test
    void preservesCompilePackageDeduplication() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("compile"), task("package"));

        BuildStep compile = singleActive(plan, project, "compile");
        BuildStep pkg = singleActive(plan, project, "package");
        assertEquals(1, activeSteps(plan, project, "compile").size(), "ascending overlap must stay deduplicated");
        assertTrue(pkg.isSuccessorOf(compile));
        assertAcyclicAndClosed(plan);
    }

    @Test
    void preservesPackageInstallDeduplication() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("package"), task("install"));

        singleActive(plan, project, "compile");
        BuildStep pkg = singleActive(plan, project, "package");
        BuildStep install = singleActive(plan, project, "install");
        assertEquals(1, activeSteps(plan, project, "package").size());
        assertEquals(1, activeSteps(plan, project, "install").size());
        assertTrue(install.isSuccessorOf(pkg));
        assertAcyclicAndClosed(plan);
    }

    @Test
    void preservesTestVerifyDeduplication() {
        MavenProject project = project("app");
        BuildPlan plan = planFor(projects(project), task("test"), task("verify"));

        singleActive(plan, project, "compile");
        singleActive(plan, project, "test");
        singleActive(plan, project, "verify");
        assertEquals(1, activeSteps(plan, project, "compile").size());
        assertEquals(1, activeSteps(plan, project, "test").size());
        assertEquals(1, activeSteps(plan, project, "verify").size());
        assertAcyclicAndClosed(plan);
    }

    @Test
    void crossGenerationBoundaryDoesNotPropagateUnrelatedProjectFailure() {
        MavenProject root = project("root");
        MavenProject bad = project("bad");
        MavenProject good = project("good");

        BuildStep badCompile = new BuildStep("compile", bad, null);
        BuildStep badAfterAll = new BuildStep("after:all", bad, null);
        badAfterAll.executeAfterUnchecked(badCompile);

        BuildStep rootAfterAll = new BuildStep("after:all", root, null);
        rootAfterAll.executeAfterUnchecked(badAfterAll);

        BuildStep badClean = new BuildStep("clean", bad, null, 1);
        badClean.executeAfterGenerationBoundary(badAfterAll);
        BuildStep rootClean = new BuildStep("clean", root, null, 1);
        rootClean.executeAfterGenerationBoundary(rootAfterAll);
        BuildStep goodClean = new BuildStep("clean", good, null, 1);

        Queue<BuildStep> ready = new ArrayDeque<>();
        badCompile.status.set(BuildStep.FAILED);
        badCompile.notifySuccessors(ready);

        badAfterAll.status.set(BuildStep.SKIPPED);
        badAfterAll.notifySuccessors(ready);

        rootAfterAll.status.set(BuildStep.SKIPPED);
        rootAfterAll.notifySuccessors(ready);

        assertEquals(Set.of(bad), rootAfterAll.failedProjects, "wrapper steps must retain the failure origin");
        assertTrue(badClean.predecessorFailed.get(), "a project's own failure must skip its next generation");
        assertFalse(
                rootClean.predecessorFailed.get(),
                "an unrelated child failure must not skip the aggregator boundary for independent work");
        assertFalse(goodClean.predecessorFailed.get(), "an unrelated project's boundary must remain executable");
    }

    @Test
    void sameGenerationCrossProjectDependencyStillPropagatesFailure() {
        MavenProject upstream = project("upstream");
        MavenProject downstream = project("downstream");

        BuildStep upstreamCompile = new BuildStep("compile", upstream, null);
        BuildStep downstreamCompile = new BuildStep("compile", downstream, null);
        downstreamCompile.executeAfterUnchecked(upstreamCompile);

        upstreamCompile.status.set(BuildStep.FAILED);
        upstreamCompile.notifySuccessors(new ArrayDeque<>());

        assertTrue(
                downstreamCompile.predecessorFailed.get(),
                "ordinary cross-project lifecycle edges must keep propagating failures");
    }

    private static BuildPlan planFor(Map<MavenProject, List<MavenProject>> projects, Task... tasks) {
        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                null, null, null, null, null, null, null, null, lifecycles, Collections.emptyList())
        .new BuildContext();
        return context.calculateMojoExecutions(projects, List.of(tasks));
    }

    private static Task task(String lifecyclePhase) {
        return new LifecycleTask(lifecyclePhase);
    }

    private static MavenProject project(String artifactId) {
        MavenProject project = new MavenProject();
        project.setGroupId("test");
        project.setArtifactId(artifactId);
        project.setVersion("1");
        project.setCollectedProjects(List.of());
        return project;
    }

    private static Map<MavenProject, List<MavenProject>> projects(MavenProject... projects) {
        Map<MavenProject, List<MavenProject>> map = new LinkedHashMap<>();
        for (MavenProject project : projects) {
            map.put(project, List.of());
        }
        return map;
    }

    private static List<BuildStep> activeSteps(BuildPlan plan, MavenProject project, String name) {
        return plan.steps(project)
                .filter(step -> !step.skip.get() && name.equals(step.name))
                .toList();
    }

    private static BuildStep singleActive(BuildPlan plan, MavenProject project, String name) {
        List<BuildStep> steps = activeSteps(plan, project, name);
        assertEquals(1, steps.size(), "expected one active " + name + " step for " + project.getArtifactId());
        return steps.get(0);
    }

    private static MojoDescriptor descriptor(String groupId, String artifactId, String goal) {
        PluginDescriptor pluginDescriptor = new PluginDescriptor();
        Plugin plugin = new Plugin();
        plugin.setGroupId(groupId);
        plugin.setArtifactId(artifactId);
        plugin.setVersion("3.5.0");
        pluginDescriptor.setPlugin(plugin);
        org.apache.maven.api.plugin.descriptor.MojoDescriptor v4 =
                org.apache.maven.api.plugin.descriptor.MojoDescriptor.newBuilder()
                        .goal(goal)
                        .build();
        return new MojoDescriptor(pluginDescriptor, v4);
    }

    private static void assertAcyclicAndClosed(BuildPlan plan) {
        List<BuildStep> allSteps = plan.allSteps().toList();
        Set<BuildStep> present = new HashSet<>();
        for (BuildStep step : allSteps) {
            assertTrue(present.add(step), "duplicate step identity in plan: " + step);
        }
        for (BuildStep step : allSteps) {
            for (BuildStep predecessor : step.predecessors) {
                assertTrue(present.contains(predecessor), "orphaned predecessor " + predecessor + " of " + step);
                assertTrue(
                        predecessor.successors.contains(step),
                        "predecessor/successor asymmetry for " + predecessor + " -> " + step);
            }
            for (BuildStep successor : step.successors) {
                assertTrue(present.contains(successor), "orphaned successor " + successor + " of " + step);
                assertTrue(
                        successor.predecessors.contains(step),
                        "successor/predecessor asymmetry for " + step + " -> " + successor);
            }
        }
        Map<BuildStep, Integer> state = new HashMap<>();
        for (BuildStep step : allSteps) {
            detectCycle(step, state, new ArrayList<>());
        }
    }

    private static void detectCycle(BuildStep step, Map<BuildStep, Integer> state, List<BuildStep> stack) {
        Integer current = state.get(step);
        if (current != null) {
            if (current == 1) {
                List<String> chain = new ArrayList<>();
                stack.forEach(s -> chain.add(s.name));
                chain.add(step.name);
                fail("cycle in build plan: " + String.join(" -> ", chain));
            }
            return;
        }
        state.put(step, 1);
        stack.add(step);
        for (BuildStep successor : step.successors) {
            assertNotNull(successor);
            detectCycle(successor, state, stack);
        }
        stack.remove(stack.size() - 1);
        state.put(step, 2);
    }
}
