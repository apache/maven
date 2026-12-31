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

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.maven.api.Lifecycle;
import org.apache.maven.api.plugin.descriptor.AfterLink;
import org.apache.maven.api.plugin.descriptor.Resolution;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.execution.ProjectDependencyGraph;
import org.apache.maven.execution.ProjectExecutionEvent;
import org.apache.maven.execution.ProjectExecutionListener;
import org.apache.maven.internal.impl.DefaultLifecycleRegistry;
import org.apache.maven.internal.transformation.TransformerManager;
import org.apache.maven.lifecycle.LifecycleExecutionException;
import org.apache.maven.lifecycle.MojoExecutionConfigurator;
import org.apache.maven.lifecycle.internal.GoalTask;
import org.apache.maven.lifecycle.internal.LifecycleExecutionPlanCalculator;
import org.apache.maven.lifecycle.internal.LifecycleTask;
import org.apache.maven.lifecycle.internal.MojoDescriptorCreator;
import org.apache.maven.lifecycle.internal.ReactorBuildStatus;
import org.apache.maven.lifecycle.internal.ReactorContext;
import org.apache.maven.lifecycle.internal.ReactorHookPhases;
import org.apache.maven.lifecycle.internal.TaskSegment;
import org.apache.maven.lifecycle.internal.stub.ExecutionEventCatapultStub;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.configuration.xml.XmlPlexusConfiguration;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.deployment.DeployRequest;
import org.eclipse.aether.installation.InstallRequest;
import org.junit.jupiter.api.Test;

import static org.apache.maven.api.Lifecycle.AFTER;
import static org.apache.maven.api.Lifecycle.Phase.PACKAGE;
import static org.apache.maven.lifecycle.internal.MojoAggregation.aggregatesChildren;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BuildPlanExecutorTest {

    @Test
    void aggregateOutputsAreReadyBeforeExternalConsumers() {
        MavenProject root = newProject();
        MavenProject child = newProject();
        child.setArtifactId("child");
        MavenProject consumer = newProject();
        consumer.setArtifactId("consumer");
        root.setCollectedProjects(List.of(child));
        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(Map.of(root, List.of(), child, List.of(root), consumer, List.of(root)));
        for (MavenProject project : List.of(root, child, consumer)) {
            context.plan.addProject(project, new HashMap<>());
        }
        BuildStep end = addStep(context.plan, root, "after:package");
        BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
        BuildStep childEnd = addStep(context.plan, child, "after:package");
        BuildStep childCompile = addStep(context.plan, child, "compile");
        BuildStep consumerCompile = addStep(context.plan, consumer, "compile");
        aggregate.executeAfter(end);
        aggregate.executeAfter(childEnd);
        childEnd.executeAfter(childCompile);
        childCompile.executeAfter(end);
        consumerCompile.executeAfter(end);

        context.linkAggregatorSteps();

        assertTrue(consumerCompile.isSuccessorOf(aggregate));
        assertFalse(childCompile.isSuccessorOf(aggregate), "do not introduce a parent/child dependency cycle");
        assertTrue(aggregate.isSuccessorOf(childEnd));
    }

    @Test
    void laterPlannedAggregatorUsesAggregationInsteadOfInheritance() {
        MavenProject root = newProject();
        MavenProject child = newProject();
        child.setArtifactId("child");
        root.setCollectedProjects(List.of(child));
        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(Map.of(root, List.of(), child, List.of()));
        context.plan.addProject(root, new HashMap<>());
        context.plan.addProject(child, new HashMap<>());
        BuildStep end = addStep(context.plan, root, "after:package");
        BuildStep childEnd = addStep(context.plan, child, "after:package");
        BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
        aggregate.executeAfter(end);
        aggregate.executeAfter(childEnd);
        context.linkAggregatorSteps();

        BuildStep childAggregate = addStep(context.plan, child, "$aggregator:package");
        childAggregate.executeAfter(childEnd);
        context.linkAggregatorSteps();

        assertTrue(aggregate.isSuccessorOf(childAggregate));
        assertFalse(childAggregate.isSuccessorOf(aggregate));
    }

    @Test
    void laterPlannedConsumerWaitsForExistingAggregator() {
        MavenProject root = newProject();
        MavenProject consumer = newProject();
        consumer.setArtifactId("consumer");
        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(Map.of(root, List.of(), consumer, List.of(root)));
        context.plan.addProject(root, new HashMap<>());
        context.plan.addProject(consumer, new HashMap<>());
        BuildStep end = addStep(context.plan, root, "after:package");
        BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
        aggregate.executeAfter(end);
        context.linkAggregatorSteps();

        BuildStep consumerCompile = addStep(context.plan, consumer, "compile");
        consumerCompile.executeAfter(end);
        context.linkAggregatorSteps();

        assertTrue(consumerCompile.isSuccessorOf(aggregate));
    }

    @Test
    void transitiveConsumerWaitsForAggregate() {
        MavenProject root = newProject();
        MavenProject child = newProject();
        child.setArtifactId("child");
        MavenProject consumer = newProject();
        consumer.setArtifactId("consumer");
        root.setCollectedProjects(List.of(child));
        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(Map.of(root, List.of(), child, List.of(root), consumer, List.of(root, child)));
        for (MavenProject project : List.of(root, child, consumer)) {
            context.plan.addProject(project, new HashMap<>());
        }
        BuildStep end = addStep(context.plan, root, "after:package");
        BuildStep childEnd = addStep(context.plan, child, "after:package");
        BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
        BuildStep consume = addStep(context.plan, consumer, "compile");
        childEnd.executeAfter(end);
        aggregate.executeAfter(childEnd);
        consume.executeAfter(childEnd);
        consume.executeAfter(end); // Elided because it is already reachable through childEnd.

        context.linkAggregatorSteps();

        assertTrue(consume.isSuccessorOf(aggregate));
        assertFalse(childEnd.isSuccessorOf(aggregate));
    }

    @Test
    void laterPhaseWaitsForAggregateWhenReadinessCannot() {
        MavenProject root = newProject();
        MavenProject child = newProject();
        child.setArtifactId("child");
        root.setCollectedProjects(List.of(child));
        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(Map.of(root, List.of(), child, List.of(root)));
        context.plan.addProject(root, new HashMap<>());
        context.plan.addProject(child, new HashMap<>());
        BuildStep end = addStep(context.plan, root, "after:package");
        BuildStep ready = addStep(context.plan, root, "ready");
        BuildStep childEnd = addStep(context.plan, child, "after:package");
        BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
        BuildStep laterPhase = addStep(context.plan, root, "install");
        ready.executeAfter(end);
        childEnd.executeAfter(ready);
        aggregate.executeAfter(childEnd);
        laterPhase.executeAfter(ready);

        context.linkAggregatorSteps();
        context.linkAggregatorSteps();

        assertFalse(ready.isSuccessorOf(aggregate));
        assertTrue(laterPhase.isSuccessorOf(aggregate));
        assertFalse(aggregate.isSuccessorOf(laterPhase));
    }

    @Test
    void nestedAggregationPrecedesAncestorRegardlessOfPlanningOrder() {
        for (boolean deferred : List.of(false, true)) {
            MavenProject root = newProject();
            MavenProject child = newProject();
            child.setArtifactId("child");
            root.setCollectedProjects(List.of(child));
            BuildPlanExecutor.BuildContext context =
                    newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
            context.plan = new BuildPlan(Map.of(root, List.of(), child, List.of(root)));
            context.plan.addProject(root, new HashMap<>());
            context.plan.addProject(child, new HashMap<>());
            BuildStep end = addStep(context.plan, root, "after:package");
            BuildStep childEnd = addStep(context.plan, child, "after:package");
            childEnd.executeAfter(end);
            BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
            aggregate.executeAfter(childEnd);
            if (deferred) {
                context.linkAggregatorSteps();
            }
            BuildStep childAggregate = addStep(context.plan, child, "$aggregator:package");
            childAggregate.executeAfter(childEnd);

            context.linkAggregatorSteps();
            context.linkAggregatorSteps();

            assertTrue(aggregate.isSuccessorOf(childAggregate));
            assertFalse(childAggregate.isSuccessorOf(aggregate));
        }
    }

    @Test
    void earlierChildAggregationPrecedesAncestorBarrier() {
        MavenProject root = newProject();
        MavenProject child = newProject();
        child.setArtifactId("child");
        root.setCollectedProjects(List.of(child));
        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(Map.of(root, List.of(), child, List.of(root)));
        context.plan.addProject(root, new HashMap<>());
        context.plan.addProject(child, new HashMap<>());
        BuildStep end = addStep(context.plan, root, "after:package");
        BuildStep childBefore = addStep(context.plan, child, "before:package");
        BuildStep childEnd = addStep(context.plan, child, "after:package");
        childBefore.executeAfter(end);
        childEnd.executeAfter(childBefore);
        BuildStep aggregate = addStep(context.plan, root, "$aggregator:package");
        aggregate.executeAfter(childEnd);
        BuildStep childAggregate = addStep(context.plan, child, "$aggregator:before:package:0");
        childAggregate.executeAfter(childBefore);
        context.aggregationEnds.put(childAggregate, childBefore);

        context.linkAggregatorSteps();

        assertTrue(aggregate.isSuccessorOf(childAggregate));
        assertTrue(childEnd.isSuccessorOf(childAggregate));
        assertFalse(childAggregate.isSuccessorOf(aggregate));
    }

    /**
     * V4 API mojos that use {@code @Resolution} annotations (populating the {@code resolutions}
     * list in the V4 mojo descriptor) must trigger cross-project ordering to upstream's
     * {@code after:package}. Without this, a downstream module starts resolving dependencies
     * before the upstream's JAR is built, causing "unresolved reference" compilation errors
     * and spurious downloads from remote repositories.
     */
    @Test
    void v4ApiMojoWithResolutionsTriggersCrossProjectOrdering() {
        // Create a V4 mojo descriptor with @Resolution — the V4 way to declare dependency resolution.
        // Crucially, this does NOT set the legacy dependencyCollection/dependencyResolution fields.
        org.apache.maven.api.plugin.descriptor.MojoDescriptor v4Mojo =
                org.apache.maven.api.plugin.descriptor.MojoDescriptor.newBuilder()
                        .goal("compile")
                        .resolutions(List.of(Resolution.newBuilder()
                                .field("dependencies")
                                .pathScope("main-compile")
                                .requestType("RESOLVE")
                                .build()))
                        .build();
        PluginDescriptor pd = new PluginDescriptor();
        pd.setPlugin(new Plugin());
        MojoDescriptor descriptor = new MojoDescriptor(pd, v4Mojo);

        assertTrue(descriptor.isV4Api(), "must be recognized as V4 API");
        assertFalse(descriptor.getMojoDescriptorV4().getResolutions().isEmpty(), "resolutions must be populated");
        assertNull(descriptor.getDependencyCollectionRequired(), "legacy field must be null");
        assertNull(descriptor.getDependencyResolutionRequired(), "legacy field must be null");

        assertTrue(
                BuildPlanExecutor.requiresDependencyOrdering(descriptor),
                "V4 API mojo with @Resolution must trigger dependency ordering");
    }

    @Test
    void legacyMojoWithDependencyResolutionTriggersCrossProjectOrdering() {
        PluginDescriptor pd = new PluginDescriptor();
        pd.setPlugin(new Plugin());
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setPluginDescriptor(pd);
        descriptor.setDependencyResolutionRequired("compile");

        assertTrue(
                BuildPlanExecutor.requiresDependencyOrdering(descriptor),
                "Legacy mojo with dependencyResolution must trigger dependency ordering");
    }

    @Test
    void mojoWithoutResolutionDoesNotTriggerOrdering() {
        PluginDescriptor pd = new PluginDescriptor();
        pd.setPlugin(new Plugin());
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setPluginDescriptor(pd);

        assertFalse(
                BuildPlanExecutor.requiresDependencyOrdering(descriptor),
                "Mojo without dependency resolution must not trigger ordering");
    }

    /**
     * End-to-end plan test: downstream module with a V4 mojo that has {@code @Resolution}
     * must wait for upstream's {@code after:package} in the build plan.
     */
    @Test
    void downstreamV4MojoWaitsForUpstreamPackage() {
        MavenProject upstream = newProject();
        upstream.setArtifactId("upstream");
        MavenProject downstream = newProject();
        downstream.setArtifactId("downstream");

        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        projects.put(upstream, List.of());
        projects.put(downstream, List.of(upstream));

        BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {}).new BuildContext();
        context.plan = new BuildPlan(projects);
        context.plan.then(calculateLifecycleMappings(projects, "package"));

        // Create a V4 mojo with @Resolution
        org.apache.maven.api.plugin.descriptor.MojoDescriptor v4Mojo =
                org.apache.maven.api.plugin.descriptor.MojoDescriptor.newBuilder()
                        .goal("compile")
                        .resolutions(List.of(Resolution.newBuilder()
                                .field("dependencies")
                                .pathScope("main-compile")
                                .requestType("RESOLVE")
                                .build()))
                        .build();
        PluginDescriptor pd = new PluginDescriptor();
        pd.setPlugin(new Plugin());
        MojoDescriptor mojoDescriptor = new MojoDescriptor(pd, v4Mojo);
        MojoExecution mojoExecution = new MojoExecution(mojoDescriptor, "default-compile");
        context.plan.requiredStep(downstream, "compile").addMojo(mojoExecution, 0);

        // Simulate what plan() does for dependency ordering
        context.plan
                .steps(downstream)
                .forEach(step -> step.executions().forEach(execution -> {
                    if (BuildPlanExecutor.requiresDependencyOrdering(execution.getMojoDescriptor())) {
                        for (MavenProject up : projects.get(downstream)) {
                            context.plan.step(up, AFTER + PACKAGE).ifPresent(step::executeAfterUnchecked);
                        }
                    }
                }));

        assertTrue(
                context.plan
                        .requiredStep(downstream, "compile")
                        .isSuccessorOf(context.plan.requiredStep(upstream, AFTER + PACKAGE)),
                "downstream compile must wait for upstream after:package when V4 mojo has @Resolution");
    }

    /**
     * When plan() adds cross-project dependency edges after initReadyQueue has already
     * initialized pendingPredecessors for those steps, the new predecessors must be counted.
     * Without this, steps become "ready" too early and phases execute out of order
     * (e.g. testCompile before compile).
     *
     * Reproducer: https://github.com/seregamorph/maven-concurrent-repro
     */
    @Test
    void lateEdgeAfterInitReadyQueueIncrementsPendingPredecessors() {
        MavenProject upstream = newProject();
        upstream.setArtifactId("upstream");
        MavenProject downstream = newProject();
        downstream.setArtifactId("downstream");

        Map<MavenProject, List<MavenProject>> projects = new LinkedHashMap<>();
        projects.put(upstream, List.of());
        projects.put(downstream, List.of(upstream));

        BuildPlan plan = new BuildPlan(projects);
        plan.then(calculateLifecycleMappings(projects, "verify"));

        // Simulate what buildInitialPlan does: add PLAN/SETUP/TEARDOWN
        for (MavenProject project : projects.keySet()) {
            BuildStep pplan = new BuildStep(BuildStep.PLAN, project, null);
            BuildStep setup = new BuildStep(BuildStep.SETUP, project, null);
            BuildStep teardown = new BuildStep(BuildStep.TEARDOWN, project, null);
            teardown.executeAfterUnchecked(setup);
            setup.executeAfterUnchecked(pplan);
            plan.steps(project).forEach(step -> {
                if (step.predecessors.stream().noneMatch(s -> s.project == project)) {
                    step.executeAfterUnchecked(setup);
                }
                if (step.successors.stream().noneMatch(s -> s.project == project)) {
                    teardown.executeAfterUnchecked(step);
                }
            });
            plan.addStep(project, pplan.name, pplan);
            plan.addStep(project, setup.name, setup);
            plan.addStep(project, teardown.name, teardown);
        }

        // First initReadyQueue — initializes pendingPredecessors for ALL steps
        java.util.Queue<BuildStep> readyQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
        plan.initReadyQueue(readyQueue);

        // Verify compile step was initialized with its lifecycle predecessors only
        BuildStep compile = plan.requiredStep(downstream, "compile");
        int countBefore = compile.pendingPredecessors.get();
        assertTrue(countBefore > 0, "compile must have pending predecessors from lifecycle");

        // Now simulate what plan() does: add a cross-project dependency edge AFTER initReadyQueue
        BuildStep upstreamAfterPackage = plan.requiredStep(upstream, AFTER + PACKAGE);
        compile.executeAfterUnchecked(upstreamAfterPackage);

        // The pending count must have been incremented
        int countAfter = compile.pendingPredecessors.get();
        assertEquals(
                countBefore + 1,
                countAfter,
                "pendingPredecessors must be incremented when a new edge is added after initReadyQueue");
    }

    /**
     * Adding an edge to a predecessor that is already done must not increment pendingPredecessors,
     * since the predecessor will never call notifySuccessors again to decrement it.
     */
    @Test
    void lateEdgeToDonePredecessorDoesNotIncrementPendingPredecessors() {
        MavenProject project = newProject();
        BuildPlan plan = new BuildPlan(Map.of(project, List.of()));
        plan.addProject(project, new HashMap<>());
        BuildStep a = addStep(plan, project, "a");
        BuildStep b = addStep(plan, project, "b");
        b.executeAfterUnchecked(a);

        java.util.Queue<BuildStep> readyQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
        plan.initReadyQueue(readyQueue);
        int countBefore = b.pendingPredecessors.get();

        // Mark a as done
        a.status.set(BuildStep.EXECUTED);

        // Add a new edge from b to a (already done)
        BuildStep c = addStep(plan, project, "c");
        c.status.set(BuildStep.EXECUTED);
        b.executeAfterUnchecked(c);

        assertEquals(
                countBefore,
                b.pendingPredecessors.get(),
                "pendingPredecessors must not change when the new predecessor is already done");
    }

    private BuildStep addStep(BuildPlan plan, MavenProject project, String name) {
        Lifecycle.Phase phase = new DefaultLifecycleRegistry(Collections.emptyList())
                .lookup("default")
                .orElseThrow()
                .allPhases()
                .filter(p -> p.name().equals("package"))
                .findFirst()
                .orElseThrow();
        BuildStep step = new BuildStep(name, project, phase);
        plan.addStep(project, name, step);
        return step;
    }

    @Test
    void teardownWaitsForAnOrdinaryDirectGoalFailure() throws Exception {
        String goal = "test:example-plugin:1:run";
        MavenProject project = newProject();
        MavenSession session = newSession(project);
        session.getRequest().setGoals(List.of(goal));

        PluginDescriptor plugin = new PluginDescriptor();
        plugin.setPlugin(new Plugin());
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setGoal("run");
        descriptor.setPluginDescriptor(plugin);
        descriptor.setMojoConfiguration(new XmlPlexusConfiguration("configuration"));
        MojoDescriptorCreator descriptors = mock(MojoDescriptorCreator.class);
        when(descriptors.getMojoDescriptor(goal, session, project)).thenReturn(descriptor);
        MojoExecutor mojoExecutor = mock(MojoExecutor.class);
        LifecycleExecutionException failure = new LifecycleExecutionException("goal failed");
        doThrow(failure).when(mojoExecutor).execute(same(session), anyList());

        TaskSegment segment = new TaskSegment(false);
        segment.getTasks().add(new GoalTask(goal));
        try (BuildPlanExecutor.BuildContext context = newDirectGoalExecutor(mojoExecutor, descriptors)
        .new BuildContext(session, newReactorContext(session), List.of(segment))) {
            BuildStep goalStep = context.plan.requiredStep(project, goal);
            assertTrue(goalStep.isSuccessorOf(context.plan.requiredStep(project, BuildStep.SETUP)));
            assertTrue(
                    context.plan.requiredStep(project, BuildStep.TEARDOWN).isSuccessorOf(goalStep),
                    "project teardown must wait for the direct goal");
            context.execute();
        }

        verify(mojoExecutor).execute(same(session), anyList());
        assertEquals(List.of(failure), session.getResult().getExceptions());
        assertTrue(session.getResult().getBuildSummary(project) instanceof org.apache.maven.execution.BuildFailure);
    }

    @Test
    void directAggregatorWaitsForEverySelectedPackageBeforeInstall() throws Exception {
        String goal = "test:example-plugin:1:aggregate";
        MavenProject root = newProject();
        MavenProject child = newProject();
        child.setArtifactId("child");
        MavenProject last = newProject();
        last.setArtifactId("last");
        root.setCollectedProjects(List.of(child, last));
        MavenSession session = newSession(root);
        session.setProjectDependencyGraph(new SingleProjectDependencyGraph(root, child, last));
        session.setProjects(List.of(root, child, last));
        session.getRequest().setGoals(List.of("package", goal, "install"));

        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setGoal("aggregate");
        descriptor.setAggregator(true);
        descriptor.setPluginDescriptor(newPluginDescriptor());
        MojoDescriptorCreator descriptors = mock(MojoDescriptorCreator.class);
        when(descriptors.getMojoDescriptor(goal, session, root)).thenReturn(descriptor);
        TaskSegment direct = new TaskSegment(true, new GoalTask(goal));
        List<TaskSegment> segments = List.of(newTaskSegment("package"), direct, newTaskSegment("install"));
        try (BuildPlanExecutor.BuildContext context = newDirectGoalExecutor(mock(MojoExecutor.class), descriptors)
        .new BuildContext(session, newReactorContext(session), segments)) {
            BuildPlan plan = context.plan;
            BuildStep collector = plan.requiredStep(root, goal);
            BuildStep held = plan.requiredStep(last, AFTER + PACKAGE);
            // Complete all available work except the last package, without relying on thread timing.
            plan.initReadyQueue(context.readyQueue);
            plan.allSteps().filter(s -> s.name.equals(BuildStep.PLAN)).forEach(s -> completeStep(context, s));
            BuildStep next;
            while ((next = context.readyQueue.poll()) != null) {
                if (next != held) {
                    assertNotEquals(collector, next, "collector became ready before the last package");
                    completeStep(context, next);
                }
            }
            assertEquals(0, held.pendingPredecessors.get());
            completeStep(context, held);
            while ((next = context.readyQueue.poll()) != null && next != collector) {
                completeStep(context, next);
            }
            assertSame(collector, next, "collector must become ready after the last package");
            for (MavenProject project : session.getProjects()) {
                assertTrue(
                        plan.requiredStep(project, "install").isSuccessorOf(collector),
                        "install must wait for collection in " + project.getArtifactId());
            }
        }
    }

    private static void completeStep(BuildPlanExecutor.BuildContext context, BuildStep step) {
        step.status.set(BuildStep.EXECUTED);
        step.notifySuccessors(context.readyQueue);
    }

    @Test
    void aggregatorGoalInvokedAloneInMultiModuleBuild() throws Exception {
        String goal = "test:example-plugin:1:run";
        MavenProject root = newProject();
        MavenProject module = newProject();
        module.setArtifactId("b");
        MavenSession session = newSession(root);
        session.setProjectDependencyGraph(new SingleProjectDependencyGraph(root, module));
        session.setProjects(List.of(root, module));
        session.getRequest().setGoals(List.of(goal));

        PluginDescriptor plugin = new PluginDescriptor();
        plugin.setPlugin(new Plugin());
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setGoal("run");
        descriptor.setAggregator(true);
        descriptor.setPluginDescriptor(plugin);
        descriptor.setMojoConfiguration(new XmlPlexusConfiguration("configuration"));
        MojoDescriptorCreator descriptors = mock(MojoDescriptorCreator.class);
        when(descriptors.getMojoDescriptor(goal, session, root)).thenReturn(descriptor);
        MojoExecutor mojoExecutor = mock(MojoExecutor.class);

        TaskSegment segment = new TaskSegment(true);
        segment.getTasks().add(new GoalTask(goal));
        try (BuildPlanExecutor.BuildContext context = newDirectGoalExecutor(mojoExecutor, descriptors)
        .new BuildContext(session, newReactorContext(session), List.of(segment))) {
            context.execute();
        }

        verify(mojoExecutor).execute(same(session), anyList());
        assertEquals(List.of(), session.getResult().getExceptions());
    }

    @Test
    void packageForkKeepsConcurrentGoalConfiguration() throws Exception {
        MavenProject project = newProject();
        MavenSession session = newSession(project);
        MojoDescriptor descriptor = mock(MojoDescriptor.class);
        when(descriptor.getGoal()).thenReturn("probe");
        when(descriptor.getId()).thenReturn("test:probe");
        when(descriptor.getMojoConfiguration()).thenReturn(new XmlPlexusConfiguration("configuration"));
        when(descriptor.getExecutePhase()).thenReturn("package");
        MojoExecution execution = new MojoExecution(descriptor, "probe", MojoExecution.Source.LIFECYCLE);
        MojoExecutionConfigurator configurator = mock(MojoExecutionConfigurator.class);
        LifecycleExecutionPlanCalculator calculator = mock(LifecycleExecutionPlanCalculator.class);
        MojoExecutor mojoExecutor = mock(MojoExecutor.class);
        try (BuildPlanExecutor.BuildContext context = new BuildPlanExecutor(
                mojoExecutor,
                new ExecutionEventCatapultStub(),
                List.of(),
                new NoopTransformerManager(),
                new BuildPlanLogger(),
                Map.of("default", configurator),
                null,
                null,
                new DefaultLifecycleRegistry(Collections.emptyList()),
                Collections.emptyList(),
                new ReactorHookPhases(),
                calculator)
        .new BuildContext(session)) {
            context.plan = new BuildPlan(Map.of(project, List.of()));
            addStep(context.plan, project, "verify").addMojo(execution, 0);
            context.configureAndExecuteStep(project, List.of(execution));
        }

        var calls = inOrder(configurator, calculator, mojoExecutor);
        calls.verify(configurator).configure(project, execution, true);
        calls.verify(calculator).calculateForkedExecutions(execution, session, Set.of("test:probe"));
        calls.verify(mojoExecutor).execute(session, List.of(execution));
    }

    /**
     * Planning a single project ({@code LifecycleExecutor.plan}) has no reactor and therefore no {@code teardown}
     * step. A legacy aggregator bound to a requested phase must still be planned, after the phase it is bound to.
     */
    @Test
    void singleProjectPlanBindsAggregatorFlagGoalToPhase() throws Exception {
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setGoal("aggregate");
        descriptor.setAggregator(true);
        descriptor.setPluginDescriptor(newPluginDescriptor());

        assertSingleProjectPlanBindsAggregatorToPackage(descriptor);
    }

    /**
     * Same as {@link #singleProjectPlanBindsAggregatorFlagGoalToPhase()} for a Maven 4 goal that aggregates through
     * {@code @After(type = CHILDREN)} instead of the legacy flag.
     */
    @Test
    void singleProjectPlanBindsAfterChildrenGoalToPhase() throws Exception {
        org.apache.maven.api.plugin.descriptor.MojoDescriptor v4Mojo =
                org.apache.maven.api.plugin.descriptor.MojoDescriptor.newBuilder()
                        .goal("aggregate")
                        .afterLinks(List.of(AfterLink.newBuilder(true)
                                .type("CHILDREN")
                                .phase("package")
                                .build()))
                        .build();
        MojoDescriptor descriptor = new MojoDescriptor(newPluginDescriptor(), v4Mojo);
        assertFalse(descriptor.isAggregator(), "must aggregate through @After(CHILDREN) only");

        assertSingleProjectPlanBindsAggregatorToPackage(descriptor);
    }

    private void assertSingleProjectPlanBindsAggregatorToPackage(MojoDescriptor descriptor) throws Exception {
        assertTrue(aggregatesChildren(descriptor), "precondition: the goal aggregates its children");
        Plugin plugin = new Plugin();
        plugin.setGroupId("test");
        plugin.setArtifactId("probe-plugin");
        plugin.setVersion("1");
        PluginExecution execution = new PluginExecution();
        execution.setId("aggregate");
        execution.setPhase("package");
        execution.addGoal("aggregate");
        plugin.addExecution(execution);
        MavenProject child = newProject();
        child.setArtifactId("child");
        MavenProject project = newProject();
        project.setCollectedProjects(List.of(child));
        project.getBuild().addPlugin(plugin);
        MavenSession session = newSession(project);
        BuildPlanExecutor executor = newAggregationExecutor(descriptor);

        try (BuildPlanExecutor.BuildContext context =
                executor.createProjectContext(session, project, List.of(newTaskSegment("package")))) {
            List<BuildStep> aggregates = context.plan
                    .steps(project)
                    .filter(step -> step.executions().anyMatch(e -> e.getMojoDescriptor() == descriptor))
                    .toList();
            assertEquals(1, aggregates.size(), "the goal must be planned exactly once");
            BuildStep aggregate = aggregates.get(0);
            assertTrue(aggregate.name.startsWith("$aggregator:"), "the goal must get its own aggregation step");
            assertTrue(
                    aggregate.isSuccessorOf(context.plan.requiredStep(project, AFTER + "package")),
                    "the goal must run after the phase it is bound to");
            assertTrue(
                    context.plan.sortedNodes().stream()
                            .flatMap(BuildStep::executions)
                            .anyMatch(e -> e.getMojoDescriptor() == descriptor),
                    "the plan returned to the caller must contain the goal");
        }
    }

    @Test
    void ordersNumberedHooksWithPlainBindingsAndExecutionPriorities() throws Exception {
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setGoal("aggregate");
        descriptor.setAggregator(true);
        descriptor.setPluginDescriptor(newPluginDescriptor());
        MavenProject project = newProject();
        Plugin plugin = new Plugin();
        plugin.setGroupId("test");
        plugin.setArtifactId("probe-plugin");
        plugin.setVersion("1");
        for (String phase : List.of("after:all[200]", "after:all[100]", "after:all", "after:all[0]")) {
            PluginExecution execution = new PluginExecution();
            execution.setId(phase);
            execution.setPhase(phase);
            execution.setPriority(phase.equals("after:all") ? 150 : 1);
            execution.addGoal("aggregate");
            plugin.addExecution(execution);
        }
        project.getBuild().addPlugin(plugin);
        try (BuildPlanExecutor.BuildContext context = newAggregationExecutor(descriptor)
                .createProjectContext(newSession(project), project, List.of(newTaskSegment("package")))) {
            BuildStep hook = context.plan.requiredStep(project, "after:all");
            assertEquals(
                    List.of("after:all[0]", "after:all[100]", "after:all", "after:all[200]"),
                    hook.executions().map(MojoExecution::getExecutionId).toList());
        }
    }

    private BuildPlanExecutor newAggregationExecutor(MojoDescriptor descriptor) throws Exception {
        MavenPluginManager plugins = mock(MavenPluginManager.class);
        when(plugins.getMojoDescriptor(any(Plugin.class), eq("aggregate"), anyList(), any()))
                .thenReturn(descriptor);
        return new BuildPlanExecutor(
                null,
                null,
                null,
                null,
                null,
                null,
                plugins,
                null,
                new DefaultLifecycleRegistry(Collections.emptyList()),
                Collections.emptyList(),
                new ReactorHookPhases(),
                null);
    }

    private static PluginDescriptor newPluginDescriptor() {
        PluginDescriptor plugin = new PluginDescriptor();
        plugin.setPlugin(new Plugin());
        return plugin;
    }

    private BuildPlanExecutor newDirectGoalExecutor(MojoExecutor mojoExecutor, MojoDescriptorCreator descriptors) {
        return new BuildPlanExecutor(
                mojoExecutor,
                new ExecutionEventCatapultStub(),
                List.of(),
                new NoopTransformerManager(),
                new BuildPlanLogger(),
                Map.of("default", (buildProject, execution, usePluginConfig) -> {}),
                null,
                descriptors,
                new DefaultLifecycleRegistry(Collections.emptyList()),
                Collections.emptyList(),
                new ReactorHookPhases(),
                null);
    }

    /**
     * A build step that throws an {@link Error} must be reported as a build failure, the same way the
     * single threaded builder reports it. Otherwise the build ends with no exception at all and Maven
     * prints BUILD SUCCESS while nothing was built.
     */
    @Test
    void errorThrownByBuildStepIsRecordedAsBuildFailure() throws Exception {
        Error thrown = new NoClassDefFoundError("some/Class");
        MavenProject project = newProject();
        MavenSession session = newSession(project);

        execute(session, project, event -> {
            throw thrown;
        });

        List<Throwable> exceptions = session.getResult().getExceptions();
        assertEquals(1, exceptions.size(), "expected the error to be recorded, but got: " + exceptions);
        assertSame(thrown, exceptions.get(0));
        assertTrue(session.getResult().getBuildSummary(project) instanceof org.apache.maven.execution.BuildFailure);
    }

    /**
     * The same for an exception, which already worked. This pins the existing behaviour so the widened
     * catch does not change it.
     */
    @Test
    void exceptionThrownByBuildStepIsRecordedAsBuildFailure() throws Exception {
        RuntimeException thrown = new IllegalStateException("nope");
        MavenProject project = newProject();
        MavenSession session = newSession(project);

        execute(session, project, event -> {
            throw thrown;
        });

        List<Throwable> exceptions = session.getResult().getExceptions();
        assertEquals(1, exceptions.size(), "expected the exception to be recorded, but got: " + exceptions);
        assertSame(thrown, exceptions.get(0));
        assertTrue(session.getResult().getBuildSummary(project) instanceof org.apache.maven.execution.BuildFailure);
    }

    /**
     * A checked exception thrown by a build step is a soft failure: the reactor must not be halted, and
     * other projects must still be built when {@code REACTOR_FAIL_AT_END} is in effect. This pins the
     * soft-failure path of {@code isFatal} so a future change does not silently break {@code --fail-at-end}
     * for ordinary plugin failures.
     */
    @Test
    void checkedExceptionThrownByBuildStepDoesNotHaltReactor() throws Exception {
        MavenProject project = newProject();
        MavenSession session = newSession(project);
        session.getRequest().setReactorFailureBehavior(MavenExecutionRequest.REACTOR_FAIL_AT_END);

        ReactorContext reactorContext = execute(session, project, event -> {}, plan -> {
            BuildStep step = plan.step(project, "validate")
                    .orElseThrow(() -> new IllegalStateException("no validate step in the plan"));
            // LifecycleExecutionException is a checked exception — the soft-failure case for isFatal.
            step.exception = new LifecycleExecutionException("plugin failure");
            step.status.set(BuildStep.FAILED);
        });

        assertTrue(
                session.getResult().getBuildSummary(project) instanceof org.apache.maven.execution.BuildFailure,
                "the project must be recorded as a failure");
        assertTrue(
                !reactorContext.getReactorBuildStatus().isHalted(),
                "a checked exception must not halt the reactor when REACTOR_FAIL_AT_END is set");
    }

    /**
     * A project can end up with more than one failure: when a build step fails, the matching after:* step is
     * still run for cleanup and may fail on its own. Those failures are reported through a wrapper exception,
     * and the wrapper is a checked exception, so reading the severity off the wrapper hides the {@link Error}
     * that is inside it. A cleanup step failing after an Error must not downgrade the build from "halt" to a
     * plain per-project failure.
     */
    @Test
    void errorIsStillFatalWhenASecondFailureJoinsIt() throws Exception {
        Error thrown = new NoClassDefFoundError("some/Class");
        MavenProject project = newProject();
        MavenSession session = newSession(project);
        // with fail-fast the build halts whatever happens, so the downgrade is only observable with fail-at-end
        session.getRequest().setReactorFailureBehavior(MavenExecutionRequest.REACTOR_FAIL_AT_END);

        ReactorContext reactorContext = execute(
                session,
                project,
                event -> {
                    throw thrown;
                },
                plan -> {
                    BuildStep cleanup = plan.step(project, Lifecycle.AFTER + "validate")
                            .orElseThrow(() -> new IllegalStateException("no after:validate step in the plan"));
                    // stands in for the cleanup step failing after the Error, the way processStep records it
                    cleanup.exception = new LifecycleExecutionException("cleanup failed");
                });

        assertTrue(
                reactorContext.getReactorBuildStatus().isHalted(),
                "an Error must halt the reactor even when a second failure is recorded for the same project, but"
                        + " the build was not halted; recorded exceptions: "
                        + session.getResult().getExceptions());
    }

    /**
     * When a build step (e.g. {@code test}) fails, the matching {@code after:test} step is run for
     * cleanup and ends up with status {@code SKIPPED}. Steps that come after it in the lifecycle
     * (e.g. {@code after:unit-test}, {@code after:verify}, {@code install}, {@code deploy}) must
     * also be skipped: they must not run as if the build had succeeded.
     *
     * <p>This is the scenario reported in
     * <a href="https://github.com/apache/maven/issues/14114">#14114</a>: with the concurrent builder,
     * {@code install} and {@code deploy} ran even when {@code test} failed, because the {@code after:*}
     * cleanup chain converted a {@code FAILED} predecessor into a {@code SKIPPED} predecessor, and the
     * subsequent {@code shouldExecute} check only guarded against {@code FAILED}, not {@code SKIPPED}.
     */
    @Test
    void afterStepSkippedStatusPropagatesAcrossNestedPhases() throws Exception {
        MavenProject project = newProject();
        MavenSession session = newSession(project);

        ReactorContext reactorContext = newReactorContext(session);
        try (BuildPlanExecutor.BuildContext context = newExecutor((BeforeProjectExecution) event -> {})
        .new BuildContext(session, reactorContext, List.of(newTaskSegment("deploy")))) {

            BuildStep testStep = context.plan
                    .step(project, "test")
                    .orElseThrow(() -> new IllegalStateException("no test step in the deploy plan"));
            testStep.exception = new LifecycleExecutionException("test failure");
            testStep.status.set(BuildStep.FAILED);
            testStep.notifySuccessors(context.readyQueue);

            context.execute();

            // after:test ran for cleanup and must be SKIPPED (not EXECUTED)
            int afterTestStatus = context.plan
                    .step(project, Lifecycle.AFTER + "test")
                    .map(s -> s.status.get())
                    .orElse(-1);
            assertEquals(
                    BuildStep.SKIPPED, afterTestStatus, "after:test must be SKIPPED (ran for cleanup) when test fails");

            // install must NOT have executed
            int installStatus = context.plan
                    .step(project, "install")
                    .map(s -> s.status.get())
                    .orElse(-1);
            assertNotEquals(
                    BuildStep.EXECUTED,
                    installStatus,
                    "install must not execute when a predecessor step (test) has failed");

            // deploy must NOT have executed
            int deployStatus = context.plan
                    .step(project, "deploy")
                    .map(s -> s.status.get())
                    .orElse(-1);
            assertNotEquals(
                    BuildStep.EXECUTED,
                    deployStatus,
                    "deploy must not execute when a predecessor step (test) has failed");
        }

        assertTrue(
                session.getResult().getBuildSummary(project) instanceof org.apache.maven.execution.BuildFailure,
                "the project must be recorded as a failure when test fails");
    }

    private ReactorContext execute(MavenSession session, MavenProject project, BeforeProjectExecution listener)
            throws Exception {
        ReactorContext reactorContext = newReactorContext(session);
        newExecutor(listener).execute(session, reactorContext, List.of(newTaskSegment()));
        return reactorContext;
    }

    /**
     * Same, but the plan is handed to {@code planCustomizer} after it is created and before it is executed.
     * A step that runs no mojo cannot be made to fail from the outside, so this is the only way to put a
     * second failure on the project.
     */
    private ReactorContext execute(
            MavenSession session,
            MavenProject project,
            BeforeProjectExecution listener,
            Consumer<BuildPlan> planCustomizer)
            throws Exception {
        return execute(session, project, listener, planCustomizer, "validate");
    }

    private ReactorContext execute(
            MavenSession session,
            MavenProject project,
            BeforeProjectExecution listener,
            Consumer<BuildPlan> planCustomizer,
            String phase)
            throws Exception {
        ReactorContext reactorContext = newReactorContext(session);
        try (BuildPlanExecutor.BuildContext context =
                newExecutor(listener).new BuildContext(session, reactorContext, List.of(newTaskSegment(phase)))) {
            planCustomizer.accept(context.plan);
            // Tests that pre-set steps to terminal states must notify successors
            // so the push-based readyQueue correctly propagates step completion.
            context.plan.allSteps().filter(BuildStep::isDone).forEach(s -> s.notifySuccessors(context.readyQueue));
            context.execute();
        }
        return reactorContext;
    }

    private ReactorContext newReactorContext(MavenSession session) {
        return new ReactorContext(
                session.getResult(),
                Thread.currentThread().getContextClassLoader(),
                new ReactorBuildStatus(session.getProjectDependencyGraph()));
    }

    private TaskSegment newTaskSegment() {
        return newTaskSegment("validate");
    }

    private TaskSegment newTaskSegment(String phase) {
        TaskSegment taskSegment = new TaskSegment(false);
        taskSegment.getTasks().add(new LifecycleTask(phase));
        return taskSegment;
    }

    private BuildPlanExecutor newExecutor(ProjectExecutionListener listener) {
        return new BuildPlanExecutor(
                null,
                new ExecutionEventCatapultStub(),
                List.of(listener),
                new NoopTransformerManager(),
                new BuildPlanLogger(),
                Map.of(),
                null,
                null,
                new DefaultLifecycleRegistry(Collections.emptyList()),
                Collections.emptyList(),
                new ReactorHookPhases(),
                null);
    }

    @SuppressWarnings("checkstyle:UnusedLocalVariable")
    private BuildPlan calculateLifecycleMappings(Map<MavenProject, List<MavenProject>> projects, String phase) {
        DefaultLifecycleRegistry lifecycles = new DefaultLifecycleRegistry(Collections.emptyList());
        BuildPlanExecutor builder = new BuildPlanExecutor(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                lifecycles,
                Collections.emptyList(),
                new ReactorHookPhases(),
                null);
        BuildPlanExecutor.BuildContext context = builder.new BuildContext();
        return context.calculateLifecycleMappings(projects, phase);
    }

    private MavenProject newProject() {
        MavenProject result = new MavenProject();
        result.setArtifactId("a");
        result.setCollectedProjects(List.of());
        return result;
    }

    private MavenSession newSession(MavenProject project) {
        MavenExecutionRequest request = new DefaultMavenExecutionRequest();
        request.setGoals(List.of("validate"));
        MavenSession result = new MavenSession(
                null, new DefaultRepositorySystemSession(h -> false), request, new DefaultMavenExecutionResult());
        result.setProjectDependencyGraph(new SingleProjectDependencyGraph(project));
        result.setProjects(List.of(project));
        return result;
    }

    private static final class SingleProjectDependencyGraph implements ProjectDependencyGraph {

        private final List<MavenProject> projects;

        private SingleProjectDependencyGraph(MavenProject... projects) {
            this.projects = List.of(projects);
        }

        @Override
        public List<MavenProject> getAllProjects() {
            return projects;
        }

        @Override
        public List<MavenProject> getSortedProjects() {
            return projects;
        }

        @Override
        public List<MavenProject> getDownstreamProjects(MavenProject project, boolean transitive) {
            return List.of();
        }

        @Override
        public List<MavenProject> getUpstreamProjects(MavenProject project, boolean transitive) {
            return List.of();
        }
    }

    private static final class NoopTransformerManager implements TransformerManager {

        @Override
        public InstallRequest remapInstallArtifacts(RepositorySystemSession session, InstallRequest request) {
            return request;
        }

        @Override
        public DeployRequest remapDeployArtifacts(RepositorySystemSession session, DeployRequest request) {
            return request;
        }

        @Override
        public void injectTransformedArtifacts(RepositorySystemSession repositorySession, MavenProject project) {}
    }

    @FunctionalInterface
    private interface BeforeProjectExecution extends ProjectExecutionListener {

        @Override
        void beforeProjectExecution(ProjectExecutionEvent event);

        @Override
        default void beforeProjectLifecycleExecution(ProjectExecutionEvent event) {}

        @Override
        default void afterProjectExecutionSuccess(ProjectExecutionEvent event) {}

        @Override
        default void afterProjectExecutionFailure(ProjectExecutionEvent event) {}
    }
}
