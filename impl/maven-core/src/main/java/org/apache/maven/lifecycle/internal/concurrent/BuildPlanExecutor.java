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

import javax.inject.Inject;
import javax.inject.Named;
import javax.xml.stream.XMLStreamException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.maven.api.Constants;
import org.apache.maven.api.Lifecycle;
import org.apache.maven.api.MonotonicClock;
import org.apache.maven.api.plugin.descriptor.AfterLink;
import org.apache.maven.api.services.LifecycleRegistry;
import org.apache.maven.api.services.MavenException;
import org.apache.maven.api.spi.LifecycleProcessor;
import org.apache.maven.api.xml.XmlNode;
import org.apache.maven.api.xml.XmlService;
import org.apache.maven.execution.BuildFailure;
import org.apache.maven.execution.BuildSuccess;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.execution.ProjectDependencyGraph;
import org.apache.maven.execution.ProjectExecutionEvent;
import org.apache.maven.execution.ProjectExecutionListener;
import org.apache.maven.impl.util.PhasingExecutor;
import org.apache.maven.internal.MultilineMessageHelper;
import org.apache.maven.internal.impl.DefaultLifecycleRegistry;
import org.apache.maven.internal.transformation.TransformerManager;
import org.apache.maven.lifecycle.LifecycleExecutionException;
import org.apache.maven.lifecycle.LifecycleNotFoundException;
import org.apache.maven.lifecycle.LifecyclePhaseNotFoundException;
import org.apache.maven.lifecycle.MojoExecutionConfigurator;
import org.apache.maven.lifecycle.internal.BuildThreadFactory;
import org.apache.maven.lifecycle.internal.CompoundProjectExecutionListener;
import org.apache.maven.lifecycle.internal.ExecutionEventCatapult;
import org.apache.maven.lifecycle.internal.GoalTask;
import org.apache.maven.lifecycle.internal.LifecycleTask;
import org.apache.maven.lifecycle.internal.MojoDescriptorCreator;
import org.apache.maven.lifecycle.internal.MojoExecutor;
import org.apache.maven.lifecycle.internal.ReactorBuildStatus;
import org.apache.maven.lifecycle.internal.ReactorContext;
import org.apache.maven.lifecycle.internal.Task;
import org.apache.maven.lifecycle.internal.TaskSegment;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.model.Profile;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoNotFoundException;
import org.apache.maven.plugin.PluginDescriptorParsingException;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.Parameter;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.eclipse.aether.repository.RemoteRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.apache.maven.api.Lifecycle.AFTER;
import static org.apache.maven.api.Lifecycle.AT;
import static org.apache.maven.api.Lifecycle.BEFORE;
import static org.apache.maven.api.Lifecycle.Phase.PACKAGE;
import static org.apache.maven.api.Lifecycle.Phase.READY;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.CREATED;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.EXECUTED;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.FAILED;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.PLAN;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.PLANNING;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.SCHEDULED;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.SETUP;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.SKIPPED;
import static org.apache.maven.lifecycle.internal.concurrent.BuildStep.TEARDOWN;

/**
 * Executes the Maven build plan in a concurrent manner, handling the lifecycle phases and plugin executions.
 * This executor implements a weave-mode build strategy, where builds are executed phase-by-phase rather than
 * project-by-project.
 *
 * <h2>Key Features:</h2>
 * <ul>
 *   <li>Concurrent execution of compatible build steps across projects</li>
 *   <li>Thread-safety validation for plugins</li>
 *   <li>Support for forked executions and lifecycle phases</li>
 *   <li>Dynamic build plan adjustment during execution</li>
 * </ul>
 *
 * <h2>Execution Strategy:</h2>
 * <p>The executor follows these main steps:</p>
 * <ol>
 *   <li>Initial plan creation based on project dependencies and task segments</li>
 *   <li>Concurrent execution of build steps while maintaining dependency order</li>
 *   <li>Dynamic replanning when necessary (e.g., for forked executions)</li>
 *   <li>Project setup, execution, and teardown phases management</li>
 * </ol>
 *
 * <h2>Thread Management:</h2>
 * <p>The number of threads used is determined by:</p>
 * <pre>
 * min(degreeOfConcurrency, numberOfProjects)
 * </pre>
 * where degreeOfConcurrency is set via the -T command-line option.
 *
 * <h2>Build Step States:</h2>
 * <ul>
 *   <li>CREATED: Initial state of a build step</li>
 *   <li>PLANNING: Step is being planned</li>
 *   <li>SCHEDULED: Step is queued for execution</li>
 *   <li>EXECUTED: Step has completed successfully</li>
 *   <li>FAILED: Step execution failed</li>
 * </ul>
 *
 * <p><strong>NOTE:</strong> This class is not part of any public API and can be changed or deleted without prior notice.</p>
 *
 * @since 3.0
 */
@Named
public class BuildPlanExecutor {

    private static final Object GLOBAL = new Object();

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final MojoExecutor mojoExecutor;
    private final ExecutionEventCatapult eventCatapult;
    private final ProjectExecutionListener projectExecutionListener;
    private final TransformerManager transformerManager;
    private final BuildPlanLogger buildPlanLogger;
    private final Map<String, MojoExecutionConfigurator> mojoExecutionConfigurators;
    private final MavenPluginManager mavenPluginManager;
    private final MojoDescriptorCreator mojoDescriptorCreator;
    private final LifecycleRegistry lifecycles;

    private final List<LifecycleProcessor> lifecycleProcessors;

    private volatile List<Lifecycle> processedLifecyclesCache;

    private static final String MAVEN_CLEAN_PLUGIN_GROUP_ID = "org.apache.maven.plugins";
    private static final String MAVEN_CLEAN_PLUGIN_ARTIFACT_ID = "maven-clean-plugin";
    private static final String CLEAN_GOAL = "clean";

    @Inject
    @SuppressWarnings("checkstyle:ParameterNumber")
    public BuildPlanExecutor(
            @Named("concurrent") MojoExecutor mojoExecutor,
            ExecutionEventCatapult eventCatapult,
            List<ProjectExecutionListener> listeners,
            TransformerManager transformerManager,
            BuildPlanLogger buildPlanLogger,
            Map<String, MojoExecutionConfigurator> mojoExecutionConfigurators,
            MavenPluginManager mavenPluginManager,
            MojoDescriptorCreator mojoDescriptorCreator,
            LifecycleRegistry lifecycles,
            List<LifecycleProcessor> lifecycleProcessors) {
        this.mojoExecutor = mojoExecutor;
        this.eventCatapult = eventCatapult;
        this.projectExecutionListener = new CompoundProjectExecutionListener(listeners);
        this.transformerManager = transformerManager;
        this.buildPlanLogger = buildPlanLogger;
        this.mojoExecutionConfigurators = mojoExecutionConfigurators;
        this.mavenPluginManager = mavenPluginManager;
        this.mojoDescriptorCreator = mojoDescriptorCreator;
        this.lifecycles = lifecycles;
        this.lifecycleProcessors = lifecycleProcessors != null ? lifecycleProcessors : Collections.emptyList();
    }

    private Lifecycle applyProcessors(Lifecycle lifecycle) {
        if (lifecycleProcessors.isEmpty()) {
            return lifecycle;
        }
        Lifecycle processed = lifecycle;
        for (LifecycleProcessor processor : lifecycleProcessors) {
            processed = processor.process(processed);
        }
        return processed;
    }

    private List<Lifecycle> processedLifecycles() {
        List<Lifecycle> cached = processedLifecyclesCache;
        if (cached == null) {
            cached = lifecycles.stream().map(this::applyProcessors).toList();
            processedLifecyclesCache = cached;
        }
        return cached;
    }

    static boolean requiresDependencyOrdering(MojoDescriptor descriptor) {
        if (descriptor.isV4Api()) {
            return !descriptor.getMojoDescriptorV4().getResolutions().isEmpty();
        }
        return descriptor.getDependencyCollectionRequired() != null
                || descriptor.getDependencyResolutionRequired() != null;
    }

    static boolean isCleanMojo(MojoDescriptor descriptor) {
        if (descriptor == null) {
            return false;
        }
        PluginDescriptor pluginDescriptor = descriptor.getPluginDescriptor();
        if (pluginDescriptor == null) {
            return false;
        }
        Plugin plugin = pluginDescriptor.getPlugin();
        String groupId = pluginDescriptor.getGroupId() != null
                ? pluginDescriptor.getGroupId()
                : plugin != null ? plugin.getGroupId() : null;
        String artifactId = pluginDescriptor.getArtifactId() != null
                ? pluginDescriptor.getArtifactId()
                : plugin != null ? plugin.getArtifactId() : null;
        return MAVEN_CLEAN_PLUGIN_GROUP_ID.equals(groupId)
                && MAVEN_CLEAN_PLUGIN_ARTIFACT_ID.equals(artifactId)
                && CLEAN_GOAL.equals(descriptor.getGoal());
    }

    public void execute(MavenSession session, ReactorContext reactorContext, List<TaskSegment> taskSegments)
            throws ExecutionException, InterruptedException {
        try (BuildContext ctx = new BuildContext(session, reactorContext, taskSegments)) {
            ctx.execute();
        }
    }

    /**
     * Creates a {@link BuildContext} for a single project, with the lifecycle plan fully
     * calculated (phases, mojo bindings, aggregator steps, fork plans). The returned context
     * can be used to inspect the plan via {@link BuildContext#getPlan()} and then execute
     * steps via {@link BuildContext#configureAndExecuteStep(MavenProject, List)}.
     *
     * @param session the current Maven session
     * @param project the project for which to calculate the plan
     * @param taskSegments the parsed task segments
     * @return a build context holding the calculated plan
     */
    public BuildContext createProjectContext(
            MavenSession session, MavenProject project, List<TaskSegment> taskSegments) {
        BuildContext ctx = new BuildContext(session);

        Map<MavenProject, List<MavenProject>> projects = Collections.singletonMap(project, Collections.emptyList());

        BuildPlan plan = new BuildPlan(projects);
        for (TaskSegment taskSegment : taskSegments) {
            BuildPlan segment = ctx.calculateMojoExecutions(projects, taskSegment.getTasks());
            plan.then(segment);
        }

        ctx.plan = plan;
        ctx.bindProjectMojos(project);
        ctx.splitAggregatorSteps(project);
        ctx.linkAggregatorSteps();

        return ctx;
    }

    public class BuildContext implements AutoCloseable {
        final MavenSession session;
        final ReactorContext reactorContext;
        final PhasingExecutor executor;
        final Map<Object, Clock> clocks = new ConcurrentHashMap<>();
        final ReadWriteLock lock = new ReentrantReadWriteLock();
        final int threads;
        int generation;
        boolean afterBoundary;
        BuildPlan plan;
        final Map<BuildStep, BuildStep> aggregationEnds = new HashMap<>();
        final Map<MavenProject, MavenProject> reactorProjects = new HashMap<>();
        /**
         * Push-based ready queue: steps whose pending-predecessor counter has dropped to
         * zero and are therefore eligible to be processed immediately. This avoids the
         * O(steps²) full-plan scan that the old {@code executePlan()} performed.
         */
        final Queue<BuildStep> readyQueue = new PriorityBlockingQueue<>(
                16, Comparator.comparingLong((BuildStep s) -> s.weight).reversed());

        BuildContext(MavenSession session, ReactorContext reactorContext, List<TaskSegment> taskSegments) {
            this.session = session;
            this.reactorContext = reactorContext;
            this.threads = Math.min(
                    session.getRequest().getDegreeOfConcurrency(),
                    session.getProjects().size());
            // Propagate the parallel flag to the root session
            session.setParallel(threads > 1);

            // Build the initial plan before creating the executor so constructor failures cannot leak it.
            this.plan = buildInitialPlan(taskSegments);
            this.executor = new PhasingExecutor(Executors.newFixedThreadPool(threads, new BuildThreadFactory()));
        }

        BuildContext() {
            this.session = null;
            this.reactorContext = null;
            this.threads = 1;
            this.executor = null;
            this.plan = null;
        }

        BuildContext(MavenSession session) {
            this.session = session;
            this.reactorContext = null;
            this.threads = 1;
            this.executor = null;
            this.plan = null;
        }

        public BuildPlan getPlan() {
            return plan;
        }

        /**
         * Configures and executes a list of mojo executions for a single project.
         */
        public void configureAndExecuteStep(MavenProject project, List<MojoExecution> executions)
                throws LifecycleExecutionException {
            BuildPlanExecutor.attachToThread(project);
            session.setCurrentProject(project);
            executions.forEach(mojoExecution -> {
                mojoExecutionConfigurator(mojoExecution).configure(project, mojoExecution, true);
                finalizeMojoConfiguration(mojoExecution);
            });
            mojoExecutor.execute(session, executions);
        }

        public BuildPlan buildInitialPlan(List<TaskSegment> taskSegments) {
            int nThreads = Math.min(
                    session.getRequest().getDegreeOfConcurrency(),
                    session.getProjects().size());
            boolean parallel = nThreads > 1;
            // Propagate the parallel flag to the root session
            session.setParallel(parallel);

            ProjectDependencyGraph dependencyGraph = session.getProjectDependencyGraph();
            MavenProject rootProject = session.getTopLevelProject();

            Map<MavenProject, List<MavenProject>> allProjects = new LinkedHashMap<>();
            dependencyGraph
                    .getSortedProjects()
                    .forEach(p -> allProjects.put(p, dependencyGraph.getUpstreamProjects(p, false)));

            BuildPlan plan = new BuildPlan(allProjects);
            for (TaskSegment taskSegment : taskSegments) {
                Map<MavenProject, List<MavenProject>> projects = taskSegment.isAggregating()
                        ? Collections.singletonMap(rootProject, allProjects.get(rootProject))
                        : allProjects;

                BuildPlan segment = calculateMojoExecutions(projects, taskSegment.getTasks());
                plan.then(segment);
            }

            // Create plan, setup and teardown
            for (MavenProject project : plan.getAllProjects().keySet()) {
                BuildStep pplan = new BuildStep(PLAN, project, null);
                pplan.status.set(PLANNING); // the plan step always need planning
                BuildStep setup = new BuildStep(SETUP, project, null);
                BuildStep teardown = new BuildStep(TEARDOWN, project, null);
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
                Stream.of(pplan, setup, teardown).forEach(step -> plan.addStep(project, step.name, step));
            }

            // Handle reactor plugins: if a project uses a plugin that is also a reactor module,
            // the project's PLAN step must wait for the plugin project's READY step.
            // This must be done after PLAN/READY steps are created above.
            applyReactorPluginConstraints(plan);

            return plan;
        }

        /**
         * Applies reactor-plugin ordering and skip-clearing constraints to a plan.
         * <p>
         * For each project that uses a plugin which is itself a reactor module, this method:
         * <ol>
         *   <li>Makes the consumer project's PLAN step wait for the plugin project's READY step.</li>
         *   <li>Clears the {@code skip} flag on the plugin project's READY step and its
         *       transitive predecessors that were actually skipped (i.e. beyond the requested
         *       phase) — including cross-project predecessors such as reactor libraries that the
         *       plugin project depends on — so that the entire dependency chain is built to the
         *       point where the plugin is READY, even when the requested phase would otherwise
         *       stop before READY (e.g. {@code initialize}).  Steps that are already not skipped
         *       (structural steps like SETUP/PLAN and phases within the requested phase) are left
         *       untouched, avoiding unnecessary empty-shell executions.</li>
         * </ol>
         * <p>
         * This method is package-private so that unit tests can exercise the logic independently
         * of the full {@link #buildInitialPlan} setup (which requires a live {@code MavenSession}).
         * Callers must ensure that PLAN steps for consumer projects and lifecycle steps (including
         * READY) for plugin projects have already been added to the plan before calling this method.
         *
         * @param plan the build plan to mutate; must already contain PLAN steps for every project
         */
        void applyReactorPluginConstraints(BuildPlan plan) {
            Map<String, MavenProject> reactorGavs =
                    plan.getAllProjects().keySet().stream().collect(Collectors.toMap(BuildPlanExecutor::gav, p -> p));
            for (MavenProject project : plan.getAllProjects().keySet()) {
                for (Plugin plugin : project.getBuild().getPlugins()) {
                    MavenProject pluginProject = reactorGavs.get(gav(plugin));
                    if (pluginProject != null && pluginProject != project) {
                        Map<Integer, BuildStep> readiesByGeneration = new LinkedHashMap<>();
                        plan.steps(pluginProject)
                                .filter(step -> READY.equals(step.name))
                                .forEach(step -> readiesByGeneration.putIfAbsent(step.generation, step));
                        if (readiesByGeneration.isEmpty()) {
                            continue;
                        }

                        // The consumer PLAN step is shared across generations, so bind its plugin
                        // descriptor after the earliest READY occurrence. Waiting for the latest
                        // occurrence can form a cycle through a consumer clean boundary (for
                        // example, downstream clean -> upstream next-generation source -> READY).
                        int earliestGeneration = readiesByGeneration.keySet().stream()
                                .min(Integer::compareTo)
                                .orElse(0);
                        BuildStep earliestReady = readiesByGeneration.get(earliestGeneration);
                        activateReadyGeneration(earliestReady);
                        plan.step(project, PLAN)
                                .ifPresent(pp -> plan.enforceReactorPluginOrdering(
                                        pp, earliestReady, project, true, readyQueue));

                        // Each generation that can execute a consumer goal must wait for the
                        // plugin READY of that same generation. This prevents reusing a plugin
                        // target from before a clean boundary while the plugin rebuilds.
                        for (Map.Entry<Integer, BuildStep> entry : readiesByGeneration.entrySet()) {
                            List<BuildStep> roots = activeGenerationRoots(plan, project, entry.getKey());
                            if (roots.isEmpty()) {
                                continue;
                            }
                            BuildStep readyStep = entry.getValue();
                            activateReadyGeneration(readyStep);
                            for (BuildStep root : roots) {
                                plan.enforceReactorPluginOrdering(root, readyStep, project, true, readyQueue);
                            }
                        }
                    }
                }
            }
        }

        /**
         * Enables only skipped steps from the READY step's own generation that are needed to
         * build the reactor plugin (and its reactor dependencies) to READY. Steps from earlier
         * generations reachable through cross-generation ordering edges are barriers, not
         * activation dependencies: traversing them must not enable phases such as install or
         * deploy that were never requested.
         */
        private void activateReadyGeneration(BuildStep readyStep) {
            readyStep
                    .allPredecessors()
                    .filter(step -> step.generation == readyStep.generation && step.skip.get())
                    .forEach(step -> step.skip.set(false));
        }

        private List<BuildStep> activeGenerationRoots(BuildPlan plan, MavenProject project, int generation) {
            return plan.steps(project)
                    .filter(step -> step.generation == generation && step.phase != null && !step.skip.get())
                    .filter(step -> step.predecessors.stream()
                            .noneMatch(predecessor -> predecessor.project == project
                                    && predecessor.generation == generation
                                    && predecessor.phase != null
                                    && !predecessor.skip.get()))
                    .toList();
        }

        private void checkUnboundVersions(BuildPlan buildPlan) {
            String defaulModelId = DefaultLifecycleRegistry.DEFAULT_LIFECYCLE_MODELID;
            List<String> unversionedPlugins = buildPlan
                    .allSteps()
                    .flatMap(step -> step.mojos.values().stream().flatMap(map -> map.values().stream()))
                    .map(MojoExecution::getPlugin)
                    .filter(p -> p.getLocation("version") != null
                            && p.getLocation("version").getSource() != null
                            && defaulModelId.equals(
                                    p.getLocation("version").getSource().getModelId()))
                    .distinct()
                    .map(Plugin::getArtifactId) // managed by us, groupId is always o.a.m.plugins
                    .toList();
            if (!unversionedPlugins.isEmpty()) {
                logger.warn(
                        "Version not locked for default bindings plugins {}, "
                                + "you should define versions in pluginManagement section of your pom.xml or parent",
                        unversionedPlugins);
            }
        }

        private void checkThreadSafety(BuildPlan buildPlan) {
            if (threads > 1) {
                Set<MojoExecution> unsafeExecutions = buildPlan
                        .allSteps()
                        .flatMap(step -> step.mojos.values().stream().flatMap(map -> map.values().stream()))
                        .filter(execution -> !execution.getMojoDescriptor().isV4Api())
                        .collect(Collectors.toSet());
                if (!unsafeExecutions.isEmpty()) {
                    for (String s : MultilineMessageHelper.format("""
                                Your build is requesting concurrent execution, but this project contains the \
                                following plugin(s) that have goals not built with Maven 4 to support concurrent \
                                execution. While this /may/ work fine, please look for plugin updates and/or \
                                request plugins be made thread-safe. If reporting an issue, report it against the \
                                plugin in question, not against Apache Maven.""")) {
                        logger.warn(s);
                    }
                    if (logger.isDebugEnabled()) {
                        Set<MojoDescriptor> unsafeGoals = unsafeExecutions.stream()
                                .map(MojoExecution::getMojoDescriptor)
                                .collect(Collectors.toSet());
                        logger.warn("The following goals are not Maven 4 goals:");
                        for (MojoDescriptor unsafeGoal : unsafeGoals) {
                            logger.warn("  {}", unsafeGoal.getId());
                        }
                    } else {
                        Set<Plugin> unsafePlugins = unsafeExecutions.stream()
                                .map(MojoExecution::getPlugin)
                                .collect(Collectors.toSet());
                        logger.warn("The following plugins are not Maven 4 plugins:");
                        for (Plugin unsafePlugin : unsafePlugins) {
                            logger.warn("  {}", unsafePlugin.getId());
                        }
                        logger.warn("");
                        logger.warn("Enable verbose output (-X) to see precisely which goals are not marked as"
                                + " thread-safe.");
                    }
                    logger.warn(MultilineMessageHelper.separatorLine());
                }
            }
        }

        void execute() {
            try (var phase = executor.phase()) {
                plan();
                executePlan();
            } catch (Exception e) {
                session.getResult().addException(e);
            }
        }

        @Override
        public void close() {
            if (this.executor != null) {
                this.executor.close();
            }
            if (plan != null && isStepTimingsEnabled()) {
                StepTimings.write(rootDirectoryOrNull(), plan);
            }
        }

        private boolean isStepTimingsEnabled() {
            return session != null
                    && Boolean.parseBoolean(session.getRequest()
                            .getUserProperties()
                            .getProperty(Constants.MAVEN_BUILDER_STEP_TIMINGS_ENABLED, "false"));
        }

        private Path rootDirectoryOrNull() {
            try {
                return session.getRootDirectory();
            } catch (IllegalStateException e) {
                return null;
            }
        }

        /**
         * Processes a single build step, deciding whether to schedule it for execution or skip it.
         *
         * @param step The build step to process
         */
        private void processStep(BuildStep step) {
            // 1. Apply reactor failure behavior to decide whether to schedule or skip
            ReactorBuildStatus status = reactorContext.getReactorBuildStatus();
            boolean isAfterStep = step.name.startsWith(AFTER);
            boolean shouldExecute;

            boolean allPredecessorsExecuted = !step.predecessorFailed.get();

            // Special case for after:* steps - they should run if their corresponding before:* step ran
            if (isAfterStep) {
                String phaseName = step.name.substring(AFTER.length());
                // Always process after:* steps for cleanup if their before:* step ran
                shouldExecute = plan.step(step.project, BEFORE + phaseName, step.generation)
                        .map(s -> {
                            int stepStatus = s.status.get();
                            return stepStatus == EXECUTED;
                        })
                        .orElse(false);

                boolean anyPredecessorFailed = step.predecessorFailed.get();

                // If any predecessor failed, we'll use a special status transition: CREATED -> SKIPPED
                // This ensures the step runs for cleanup but is marked as skipped in the end
                if (shouldExecute && anyPredecessorFailed) {
                    // We'll run the step but mark it as SKIPPED instead of SCHEDULED
                    if (step.status.compareAndSet(CREATED, SKIPPED)) {
                        logger.debug(
                                "Running after:* step {} for cleanup but marking it as SKIPPED because a predecessor failed",
                                step);
                        executor.execute(() -> {
                            try {
                                executeStep(step);
                                executePlan();
                            } catch (Throwable e) {
                                step.status.compareAndSet(SKIPPED, FAILED);
                                // Store the failure in the step for handling in the TEARDOWN phase
                                step.exception = e;
                                logger.debug("Stored exception for step {} to be handled in TEARDOWN phase", step, e);
                                lock.readLock().lock();
                                try {
                                    step.notifySuccessors(readyQueue);
                                } finally {
                                    lock.readLock().unlock();
                                }
                                executePlan();
                            }
                        });
                        return; // Skip the rest of the method since we've handled this step
                    }
                }
            } else if (TEARDOWN.equals(step.name)) {
                // TEARDOWN should always run to ensure proper cleanup and error handling
                // We'll handle success/failure reporting inside the TEARDOWN phase
                shouldExecute = true;
            } else {
                // For regular steps:
                // Don't run for halted builds, blacklisted projects, or if predecessors failed
                shouldExecute = !status.isHalted()
                        && !status.isBlackListed(step.project)
                        && allPredecessorsExecuted
                        && (!step.name.startsWith("$aggregator:") || aggregationWorkSucceeded(step));
            }

            // 2. Either schedule the step or mark it as skipped based on the decision
            if (shouldExecute && step.status.compareAndSet(CREATED, SCHEDULED)) {
                boolean nextIsPlanning = step.successors.stream().anyMatch(st -> PLAN.equals(st.name));
                executor.execute(() -> {
                    boolean stepCompleted = false;
                    try {
                        executeStep(step);
                        stepCompleted = true;
                        if (nextIsPlanning) {
                            lock.writeLock().lock();
                            try {
                                plan();
                            } finally {
                                lock.writeLock().unlock();
                            }
                        }
                        executePlan();
                    } catch (Throwable e) {
                        if (!stepCompleted) {
                            step.status.compareAndSet(SCHEDULED, FAILED);
                            step.exception = e;
                            logger.debug("Stored exception for step {} to be handled in TEARDOWN phase", step, e);
                            lock.readLock().lock();
                            try {
                                step.notifySuccessors(readyQueue);
                            } finally {
                                lock.readLock().unlock();
                            }
                        }
                        executePlan();
                    }
                });
            } else if (step.status.compareAndSet(CREATED, SKIPPED)) {
                // Skip the step and provide a specific reason
                if (!shouldExecute) {
                    if (status.isHalted()) {
                        logger.debug("Skipping step {} because the build is halted", step);
                    } else if (status.isBlackListed(step.project)) {
                        logger.debug("Skipping step {} because the project is blacklisted", step);
                    } else if (TEARDOWN.equals(step.name)) {
                        // This should never happen given we always process TEARDOWN steps
                        logger.warn("Unexpected skipping of TEARDOWN step {}", step);
                    } else {
                        logger.debug("Skipping step {} because a dependency has failed", step);
                    }
                } else {
                    // Skip because predecessors failed or were skipped
                    logger.debug(
                            "Skipping step {} because one or more predecessors did not execute successfully", step);
                }
                step.notifySuccessors(readyQueue);
            }
        }

        private boolean aggregationWorkSucceeded(BuildStep step) {
            // Cleanup steps may finish successfully after nested work failed or was skipped.
            // They are not proof that the work required by an aggregator completed.
            return step.allPredecessors()
                    .filter(predecessor -> predecessor != step)
                    .allMatch(predecessor -> predecessor.exception == null
                            && predecessor.status.get() != FAILED
                            && (!predecessor.hasExecutions() || predecessor.status.get() == EXECUTED));
        }

        private void executePlan() {
            // Even if the build is halted, we still want to execute TEARDOWN and after:* steps
            // for proper cleanup, so we don't return early here
            Clock global = getClock(GLOBAL);
            global.start();
            while (true) {
                lock.readLock().lock();
                try {
                    BuildStep step;
                    while ((step = readyQueue.poll()) != null) {
                        if (step.isCreated()) {
                            processStep(step);
                        }
                    }
                } finally {
                    lock.readLock().unlock();
                }
                // A project's PLAN step has predecessor constraints (for example a reactor
                // plugin READY step). If such a predecessor finishes without executing, the
                // PLAN cannot be bound; skip it so its setup/teardown chain completes and the
                // original failure is reported instead of leaving the build silently incomplete.
                if (!skipBlockedPlanSteps()) {
                    break;
                }
            }
        }

        private boolean skipBlockedPlanSteps() {
            List<BuildStep> blocked = new ArrayList<>();
            lock.writeLock().lock();
            try {
                for (BuildStep step : plan.allSteps().toList()) {
                    if (PLAN.equals(step.name) && step.status.get() == BuildStep.PLANNING) {
                        boolean allDone = step.predecessors.stream().allMatch(BuildStep::isDone);
                        boolean allExecuted = step.predecessors.stream()
                                .allMatch(predecessor -> predecessor.status.get() == EXECUTED);
                        if (allDone && !allExecuted) {
                            blocked.add(step);
                        }
                    }
                }
                if (blocked.isEmpty()) {
                    return false;
                }
                for (BuildStep step : blocked) {
                    if (step.status.compareAndSet(BuildStep.PLANNING, SKIPPED)) {
                        step.notifySuccessors(readyQueue);
                    }
                }
                return true;
            } finally {
                lock.writeLock().unlock();
            }
        }

        /**
         * Executes a single build step, which can be one of:
         * - PLAN: Project build planning
         * - SETUP: Project initialization
         * - TEARDOWN: Project cleanup
         * - Default: Actual mojo/plugin executions
         *
         * @param step The build step to execute
         * @throws IOException If there's an IO error during execution
         * @throws LifecycleExecutionException If there's a lifecycle execution error
         */
        private void executeStep(BuildStep step) throws IOException, LifecycleExecutionException {
            step.startTime = MonotonicClock.now();
            try {
                Clock clock = getClock(step.project);
                switch (step.name) {
                    case PLAN:
                        // Planning steps should be executed out of normal execution
                        throw new IllegalStateException();
                    case SETUP:
                        attachToThread(step);
                        transformerManager.injectTransformedArtifacts(session.getRepositorySession(), step.project);
                        projectExecutionListener.beforeProjectExecution(
                                new ProjectExecutionEvent(session, step.project));
                        List<MojoExecution> executionPlan = executionPlan(step.project);
                        projectExecutionListener.beforeProjectLifecycleExecution(
                                new ProjectExecutionEvent(session, step.project, executionPlan));
                        eventCatapult.fire(ExecutionEvent.Type.ProjectStarted, session, null);
                        break;
                    case TEARDOWN:
                        attachToThread(step);

                        // Check if there are any stored exceptions for this project
                        List<Throwable> failures = null;
                        boolean allWorkExecuted = true;
                        for (BuildStep projectStep : plan.steps(step.project).toList()) {
                            Throwable exception = projectStep.exception;
                            if (exception != null) {
                                if (failures == null) {
                                    failures = new ArrayList<>();
                                }
                                failures.add(exception);
                            }
                            // Only steps that carry mojo executions represent work that was asked for.
                            // The plan holds a step for every phase of the lifecycle, so a project that
                            // has run everything requested of it still has empty steps left over for the
                            // phases beyond the requested tasks. Those get skipped as soon as the reactor
                            // is halted, and must not turn a completed project into a skipped one.
                            if (projectStep != step
                                    && projectStep.status.get() != EXECUTED
                                    && projectStep.hasExecutions()) {
                                allWorkExecuted = false;
                            }
                        }

                        // A project whose setup never ran was never started at all: it is genuinely
                        // skipped, even when it has no work of its own (an aggregator, for instance).
                        boolean projectStarted = plan.step(step.project, SETUP)
                                .map(setup -> setup.status.get() == EXECUTED)
                                .orElse(false);

                        if (failures != null) {
                            // Handle the stored exception
                            Throwable failure;
                            if (failures.size() == 1) {
                                failure = failures.get(0);
                            } else {
                                failure = new LifecycleExecutionException("Error building project");
                                failures.forEach(failure::addSuppressed);
                            }
                            List<MojoExecution> failedPlan = executionPlan(step.project);
                            handleBuildError(reactorContext, session, step.project, failure, isFatal(failures));
                            projectExecutionListener.afterProjectExecutionFailure(
                                    new ProjectExecutionEvent(session, step.project, failedPlan, failure));
                        } else if (projectStarted && allWorkExecuted) {
                            // If there were no failures, report success
                            List<MojoExecution> successfulPlan = executionPlan(step.project);
                            projectExecutionListener.afterProjectExecutionSuccess(
                                    new ProjectExecutionEvent(session, step.project, successfulPlan));
                            reactorContext
                                    .getResult()
                                    .addBuildSummary(
                                            new BuildSuccess(step.project, clock.wallTime(), clock.execTime()));
                            eventCatapult.fire(ExecutionEvent.Type.ProjectSucceeded, session, null);
                        } else {
                            eventCatapult.fire(ExecutionEvent.Type.ProjectSkipped, session, null);
                        }
                        break;
                    default:
                        List<MojoExecution> executions = step.executions().toList();
                        if (!executions.isEmpty()) {
                            try {
                                ReactorPluginDescriptorRefresher.refreshReactorPluginDescriptors(
                                        plan, step, executions);
                            } catch (IOException e) {
                                throw new LifecycleExecutionException(
                                        "Failed to refresh reactor plugin descriptor for " + step, e);
                            }
                            attachToThread(step);
                            clock.start();
                            try {
                                executions.forEach(mojoExecution -> {
                                    mojoExecutionConfigurator(mojoExecution)
                                            .configure(step.project, mojoExecution, true);
                                    finalizeMojoConfiguration(mojoExecution);
                                });
                                mojoExecutor.execute(session, executions);
                            } finally {
                                clock.stop();
                            }
                        }
                        break;
                }
            } finally {
                step.endTime = MonotonicClock.now();
            }
            step.status.compareAndSet(SCHEDULED, EXECUTED);
            lock.readLock().lock();
            try {
                step.notifySuccessors(readyQueue);
            } finally {
                lock.readLock().unlock();
            }
        }

        /**
         * Tells whether any of the failures collected for a project must halt the build. Several failures are
         * reported through a wrapper, and a wrapper is always a checked exception, so an {@link Error} among
         * them can only be seen by looking at the failures themselves.
         *
         * @param failures The failures collected for a single project
         * @return {@code true} if the build must be halted; checked exceptions (ordinary plugin failures) are
         *         soft and allow the reactor to continue with other projects, while {@link RuntimeException}s
         *         and {@link Error}s indicate an unexpected JVM or framework state and halt the build
         */
        private static boolean isFatal(List<Throwable> failures) {
            return failures.stream().anyMatch(t -> t instanceof RuntimeException || !(t instanceof Exception));
        }

        private void attachToThread(BuildStep step) {
            BuildPlanExecutor.attachToThread(step.project);
            session.setCurrentProject(step.project);
        }

        private Clock getClock(Object key) {
            return clocks.computeIfAbsent(key, p -> new Clock());
        }

        private void plan() {
            lock.writeLock().lock();
            try {
                if (reactorProjects.isEmpty()) {
                    plan.getAllProjects().keySet().forEach(project -> reactorProjects.put(project, project));
                }
                Set<BuildStep> planSteps = plan.allSteps()
                        .filter(step -> PLAN.equals(step.name))
                        .filter(step -> step.predecessors.stream().allMatch(s -> s.status.get() == EXECUTED))
                        .filter(step -> step.status.compareAndSet(PLANNING, SCHEDULED))
                        .collect(Collectors.toSet());
                for (BuildStep step : planSteps) {
                    bindProjectMojos(step.project);
                }

                for (BuildStep step : planSteps) {
                    splitAggregatorSteps(step.project);
                    plan.steps(step.project)
                            .filter(executionStep -> executionStep.phase != null)
                            .forEach(executionStep -> executionStep.executions().forEach(execution -> {
                                MojoDescriptor descriptor = execution.getMojoDescriptor();
                                if (requiresDependencyOrdering(descriptor)) {
                                    for (MavenProject upstream :
                                            plan.getAllProjects().get(step.project)) {
                                        stepAtOrBeforeGeneration(upstream, AFTER + PACKAGE, executionStep.generation)
                                                .ifPresent(executionStep::executeAfterUnchecked);
                                    }
                                }
                            }));
                }
                linkAggregatorSteps();

                BuildPlan buildPlan = plan;
                for (BuildStep step :
                        planSteps.stream().flatMap(p -> plan.steps(p.project)).toList()) {
                    for (MojoExecution execution : step.executions().toList()) {
                        buildPlan = computeForkPlan(step, execution, buildPlan);
                    }
                }

                for (BuildStep step : planSteps) {
                    MavenProject project = step.project;
                    buildPlanLogger.writePlan(plan, project);
                    step.status.compareAndSet(SCHEDULED, EXECUTED);
                }

                Map<String, Long> previousTimings = Map.of();
                if (isStepTimingsEnabled()) {
                    Path rootDir = rootDirectoryOrNull();
                    if (rootDir != null) {
                        previousTimings = StepTimings.read(rootDir);
                    }
                }
                plan.computeWeights(previousTimings);

                plan.initReadyQueue(readyQueue);

                for (BuildStep step : planSteps) {
                    step.notifySuccessors(readyQueue);
                }

                checkThreadSafety(plan);
                checkUnboundVersions(plan);
            } finally {
                lock.writeLock().unlock();
            }
        }

        private List<MojoExecution> executionPlan(MavenProject project) {
            return plan.steps(project).flatMap(BuildStep::executions).toList();
        }

        void bindProjectMojos(MavenProject project) {
            Map<String, MavenProject> reactorGavs = new HashMap<>();
            if (plan.getAllProjects() != null) {
                plan.getAllProjects().keySet().forEach(p -> reactorGavs.put(gav(p), p));
            }
            for (Plugin plugin : project.getBuild().getPlugins()) {
                MavenProject reactorPluginProject = reactorGavs.get(gav(plugin));
                if (reactorPluginProject == project) {
                    reactorPluginProject = null;
                }
                for (PluginExecution execution : plugin.getExecutions()) {
                    for (String goal : execution.getGoals()) {
                        String declaredPhase = execution.getPhase();
                        String resolved = declaredPhase != null ? resolvePhase(declaredPhase) : null;
                        List<BuildStep> phaseSteps = resolved != null ? activePhaseSteps(project, resolved) : List.of();
                        if (declaredPhase != null && phaseSteps.isEmpty()) {
                            // Explicit phase not part of any active lifecycle step in this
                            // plan: avoid resolving the plugin as the default delegate does.
                            continue;
                        }
                        MojoDescriptor mojoDescriptor = getMojoDescriptor(project, plugin, goal);
                        String phase = declaredPhase != null ? declaredPhase : mojoDescriptor.getPhase();
                        if (phase == null) {
                            continue;
                        }
                        if (declaredPhase == null) {
                            resolved = resolvePhase(phase);
                            phaseSteps = activePhaseSteps(project, resolved);
                        }
                        for (BuildStep n : phaseSteps) {
                            bindProjectMojo(project, plugin, execution, goal, mojoDescriptor, n, reactorPluginProject);
                        }
                    }
                }
            }

            // Compute fork plans
            BuildPlan buildPlan = plan;
            for (BuildStep step : plan.steps(project).toList()) {
                for (MojoExecution execution : step.executions().toList()) {
                    buildPlan = computeForkPlan(step, execution, buildPlan);
                }
            }
            plan = buildPlan;
        }

        private String resolvePhase(String phase) {
            String resolved = plan.aliases().getOrDefault(phase, phase);
            return resolved.startsWith(AT) ? resolved.substring(AT.length()) : resolved;
        }

        private List<BuildStep> activePhaseSteps(MavenProject project, String resolvedPhase) {
            return plan.steps(project)
                    .filter(step -> resolvedPhase.equals(step.name) && !step.skip.get())
                    .toList();
        }

        private void bindProjectMojo(
                MavenProject project,
                Plugin plugin,
                PluginExecution execution,
                String goal,
                MojoDescriptor mojoDescriptor,
                BuildStep step,
                MavenProject reactorPluginProject) {
            String phase = execution.getPhase() != null ? execution.getPhase() : mojoDescriptor.getPhase();
            String resolvedPhase = resolvePhase(phase);
            MojoExecution mojoExecution = new MojoExecution(mojoDescriptor, execution.getId());
            mojoExecution.setLifecyclePhase(phase);
            if (requiresAggregation(step, mojoExecution)
                    && inheritedFromReactorAncestor(project, plugin, execution, goal, resolvedPhase, step.generation)) {
                return;
            }
            step.addMojo(mojoExecution, execution.getPriority());
            applyAfterLinks(mojoDescriptor, project, resolvedPhase, step.generation);
            if (reactorPluginProject != null) {
                applyReactorPluginMojoReadiness(project, reactorPluginProject, step);
            }
        }

        private void applyReactorPluginMojoReadiness(MavenProject project, MavenProject pluginProject, BuildStep step) {
            BuildPlan.ReactorPluginReadiness readiness = plan.reactorPluginReadiness(pluginProject, step.generation);
            if (readiness.ready() != null) {
                activateReadyGeneration(readiness.ready());
                plan.enforceReactorPluginOrdering(
                        step, readiness.ready(), project, readiness.allowElision(), readyQueue);
            }
            for (BuildStep cleanup : readiness.cleanAfter()) {
                plan.enforceReactorPluginCleanupOrdering(cleanup, step, project, readyQueue);
            }
            if (readiness.cleanBefore() != null) {
                plan.enforceReactorPluginOrdering(step, readiness.cleanBefore(), project, false, readyQueue);
            }
        }

        private boolean requiresAggregation(BuildStep step, MojoExecution execution) {
            // Legacy phases such as prepare-package resolve to hooks, but retain ordinary
            // lifecycle aggregation semantics. Explicit native hooks keep their own semantics.
            return step.phase != null
                    && execution.getLifecyclePhase() != null
                    && execution.getMojoDescriptor().isAggregator()
                    && (!(step.name.startsWith(BEFORE) || step.name.startsWith(AFTER))
                            || !step.name.equals(execution.getLifecyclePhase()));
        }

        private void splitAggregatorSteps(MavenProject project) {
            for (BuildStep step : plan.steps(project)
                    .filter(s -> !s.name.startsWith("$aggregator:"))
                    .filter(s -> !s.skip.get())
                    .filter(s -> s.executions().anyMatch(execution -> requiresAggregation(s, execution)))
                    .toList()) {
                var executions = step.mojos.entrySet().stream()
                        .flatMap(entry -> entry.getValue().values().stream()
                                .map(execution -> Map.entry(entry.getKey(), execution)))
                        .toList();
                step.mojos.clear();
                String endName =
                        step.name.startsWith(BEFORE) || step.name.startsWith(AFTER) ? step.name : AFTER + step.name;
                BuildStep phaseEnd = plan.requiredStep(project, endName, step.generation);
                BuildStep target = step;
                int segment = 0;
                for (var entry : executions) {
                    MojoExecution execution = entry.getValue();
                    if (requiresAggregation(step, execution)) {
                        String name = step.generation == 0
                                ? "$aggregator:" + step.name + ":" + segment++
                                : "$aggregator:" + step.generation + ":" + step.name + ":" + segment++;
                        BuildStep aggregate = new BuildStep(name, project, step.phase, step.generation);
                        aggregate.executeAfter(target);
                        aggregate.executeAfter(phaseEnd);
                        if (project.getCollectedProjects() != null) {
                            for (MavenProject child : project.getCollectedProjects()) {
                                stepAtOrBeforeGeneration(child, endName, step.generation)
                                        .ifPresent(aggregate::executeAfter);
                            }
                        }
                        plan.requiredStep(project, TEARDOWN).executeAfter(aggregate);
                        plan.addStep(project, name, aggregate);
                        aggregationEnds.put(aggregate, phaseEnd);
                        target = aggregate;
                    }
                    target.addMojo(execution, entry.getKey());
                }
            }
        }

        void linkAggregatorSteps() {
            // Resolve nested aggregation before downstream barriers, independent of planning order.
            Map<BuildStep, BuildStep> ends = new LinkedHashMap<>();
            Map<MavenProject, List<BuildStep>> byProject = new HashMap<>();
            plan.allSteps().filter(step -> step.name.startsWith("$aggregator:")).forEach(aggregate -> {
                BuildStep end = aggregationEnds.getOrDefault(
                        aggregate,
                        plan.requiredStep(aggregate.project, AFTER + aggregate.phase.name(), aggregate.generation));
                ends.put(aggregate, end);
                byProject
                        .computeIfAbsent(aggregate.project, p -> new ArrayList<>())
                        .add(aggregate);
            });
            ends.forEach((aggregate, end) -> {
                Set<BuildStep> prerequisites = aggregate.allPredecessors().collect(Collectors.toSet());
                if (aggregate.project.getCollectedProjects() != null) {
                    for (MavenProject child : aggregate.project.getCollectedProjects()) {
                        for (BuildStep childAggregate : byProject.getOrDefault(child, List.of())) {
                            if (!prerequisites.contains(ends.get(childAggregate))) {
                                continue;
                            }
                            if (childAggregate.isSuccessorOf(aggregate)) {
                                throw new IllegalStateException(
                                        "Cyclic aggregation ordering between " + aggregate + " and " + childAggregate);
                            }
                            aggregate.executeAfter(childAggregate);
                        }
                    }
                }
            });
            ends.forEach((aggregate, end) -> {
                Set<BuildStep> prerequisites = aggregate.allPredecessors().collect(Collectors.toSet());
                Set<BuildStep> visited = new HashSet<>();
                var successors = new ArrayDeque<>(List.copyOf(end.successors));
                while (!successors.isEmpty()) {
                    BuildStep successor = successors.removeFirst();
                    if (successor == aggregate || !visited.add(successor)) {
                        continue;
                    }
                    if (prerequisites.contains(successor)) {
                        // Ordinary parent outputs may be needed to build aggregate inputs.
                        // Continue beyond that readiness point instead of losing the barrier.
                        successors.addAll(List.copyOf(successor.successors));
                    } else {
                        successor.executeAfter(aggregate);
                    }
                }
            });
            plan.invalidateOrdering();
        }

        private boolean inheritedFromReactorAncestor(
                MavenProject project,
                Plugin plugin,
                PluginExecution execution,
                String goal,
                String phase,
                int generation) {
            if (declaredInProject(project, plugin, execution, goal)) {
                return false;
            }
            for (MavenProject parent = project.getParent(); parent != null; parent = parent.getParent()) {
                MavenProject reactorParent = reactorProjects.get(parent);
                MavenProject ancestor = reactorParent != null ? reactorParent : parent;
                for (Plugin parentPlugin : ancestor.getBuild().getPlugins()) {
                    if (!parentPlugin.getKey().equals(plugin.getKey())) {
                        continue;
                    }
                    boolean matchingExecution = false;
                    for (PluginExecution parentExecution : parentPlugin.getExecutions()) {
                        if (!parentExecution.getId().equals(execution.getId())) {
                            continue;
                        }
                        matchingExecution = true;
                        boolean inherited = parentExecution.getInherited() != null
                                ? parentExecution.isInherited()
                                : parentPlugin.isInherited();
                        if (!inherited || !Objects.equals(parentPlugin.getVersion(), plugin.getVersion())) {
                            return false;
                        }
                        if (parentExecution.getGoals().contains(goal)
                                && reactorParent != null
                                && reactorParent.getCollectedProjects() != null
                                && reactorParent.getCollectedProjects().contains(project)) {
                            MojoDescriptor descriptor = getMojoDescriptor(reactorParent, parentPlugin, goal);
                            String parentPhase = parentExecution.getPhase() != null
                                    ? parentExecution.getPhase()
                                    : descriptor.getPhase();
                            String resolved = plan.aliases().getOrDefault(parentPhase, parentPhase);
                            if (resolved != null && resolved.startsWith(AT)) {
                                resolved = resolved.substring(AT.length());
                            }
                            if (descriptor.isAggregator()
                                    && Objects.equals(resolved, phase)
                                    && stepAtOrBeforeGeneration(reactorParent, phase, generation)
                                            .filter(step -> !step.skip.get())
                                            .isPresent()) {
                                return true;
                            }
                        }
                    }
                    if (!matchingExecution && !parentPlugin.isInherited()) {
                        return false;
                    }
                }
            }
            return false;
        }

        private boolean declaredInProject(MavenProject project, Plugin plugin, PluginExecution execution, String goal) {
            // Goal locations survive model interpolation. Compare their POM paths rather
            // than raw coordinates, which may contain expressions such as ${pluginGroup}.
            InputLocation goals = execution.getLocation("goals");
            InputLocation location = goals == null
                    ? null
                    : goals.getLocation(execution.getGoals().indexOf(goal));
            if (declaredInProject(project, location)) {
                return true;
            }
            var model = project.getOriginalModel();
            if (model == null) {
                return false;
            }
            Stream<Plugin> plugins = model.getBuild() == null ? Stream.empty() : model.getBuild().getPlugins().stream();
            Set<String> activeProfiles = project.getActiveProfiles() == null
                    ? Set.of()
                    : project.getActiveProfiles().stream()
                            .filter(profile -> declaredInProject(project, profile.getLocation("")))
                            .map(Profile::getId)
                            .collect(Collectors.toSet());
            plugins = Stream.concat(
                    plugins,
                    // Merged goal lists do not retain every source location. Local profiles
                    // in the effective model preserve their interpolated declarations.
                    project.getModel().getProfiles().stream()
                            .filter(profile -> activeProfiles.contains(profile.getId()))
                            .filter(profile -> profile.getBuild() != null)
                            .flatMap(profile -> profile.getBuild().getPlugins().stream()));
            return plugins.filter(p -> p.getKey().equals(plugin.getKey()))
                    .flatMap(p -> p.getExecutions().stream())
                    .anyMatch(e ->
                            e.getId().equals(execution.getId()) && e.getGoals().contains(goal));
        }

        private boolean declaredInProject(MavenProject project, InputLocation location) {
            return location != null
                    && location.getSource() != null
                    && project.getFile() != null
                    && project.getFile()
                            .toPath()
                            .toUri()
                            .toString()
                            .equals(location.getSource().getLocation());
        }

        /**
         * Applies lifecycle ordering constraints from {@code @After} annotations on a mojo descriptor.
         * Each {@link AfterLink} is translated into build step ordering edges, matching the same
         * semantics as {@link Lifecycle.Link} processing in {@code calculateLifecycleMappings}.
         *
         * @param mojoDescriptor the mojo descriptor that may contain after links
         * @param project the project the mojo is bound to
         * @param resolvedPhase the resolved phase the mojo is bound to
         */
        private void applyAfterLinks(
                MojoDescriptor mojoDescriptor, MavenProject project, String resolvedPhase, int generation) {
            List<AfterLink> afterLinks = mojoDescriptor.getMojoDescriptorV4().getAfterLinks();
            if (afterLinks == null || afterLinks.isEmpty()) {
                return;
            }
            for (AfterLink afterLink : afterLinks) {
                String targetPhase = afterLink.getPhase();
                String type = afterLink.getType();
                if ("PROJECT".equals(type)) {
                    // Same-project ordering: this phase starts after target phase completes
                    stepAtOrBeforeGeneration(project, AFTER + targetPhase, generation)
                            .ifPresent(targetAfter -> plan.requiredStep(project, BEFORE + resolvedPhase, generation)
                                    .executeAfterUnchecked(targetAfter));
                } else if ("DEPENDENCIES".equals(type)) {
                    // Cross-project ordering: this phase starts after each dependency's target phase completes
                    String scope = afterLink.getScope();
                    for (MavenProject dep :
                            filterByScope(project, plan.getAllProjects().get(project), scope)) {
                        stepAtOrBeforeGeneration(dep, AFTER + targetPhase, generation)
                                .ifPresent(depAfter -> plan.requiredStep(project, BEFORE + resolvedPhase, generation)
                                        .executeAfterUnchecked(depAfter));
                    }
                } else if ("CHILDREN".equals(type)) {
                    // Parent-child ordering: bidirectional coordination with child modules
                    BuildStep before = plan.requiredStep(project, BEFORE + resolvedPhase, generation);
                    BuildStep after = plan.requiredStep(project, AFTER + resolvedPhase, generation);
                    if (project.getCollectedProjects() != null) {
                        project.getCollectedProjects().forEach(child -> {
                            stepAtOrBeforeGeneration(child, BEFORE + targetPhase, generation)
                                    .ifPresent(before::executeBeforeUnchecked);
                            stepAtOrBeforeGeneration(child, AFTER + targetPhase, generation)
                                    .ifPresent(after::executeAfterUnchecked);
                        });
                    }
                }
            }
        }

        /**
         * Filters upstream projects by dependency scope. If the scope is null or empty,
         * all upstream projects are returned. Otherwise, only projects that the given
         * project depends on with a matching scope are included.
         * <p>
         * The scope parameter is a lifecycle dependency scope (as declared in
         * {@link org.apache.maven.api.DependencyScope}). It is expanded to match all
         * artifact scopes that contribute to that dependency scope for build ordering:
         * <ul>
         *   <li>{@code "compile"} matches compile, provided, system, and null-scoped
         *       (Maven default) dependencies</li>
         *   <li>{@code "runtime"} matches compile, runtime, and null-scoped dependencies</li>
         *   <li>{@code "test"} matches all scopes</li>
         *   <li>{@code "test-only"} matches only test-scoped dependencies</li>
         * </ul>
         * This ensures that reactor dependencies contributing to a given classpath are
         * properly ordered in the build plan (e.g. a provided-scope reactor dependency
         * is built before the consumer's compile phase).
         *
         * @param project the project whose dependencies to check
         * @param upstreamProjects the list of upstream reactor projects
         * @param scope the lifecycle dependency scope to filter by, or null/empty for all
         * @return the filtered list of upstream projects
         */
        static List<MavenProject> filterByScope(
                MavenProject project, List<MavenProject> upstreamProjects, String scope) {
            if (scope == null || scope.isEmpty()) {
                return upstreamProjects;
            }
            Set<String> matchingScopes = expandScope(scope);
            return upstreamProjects.stream()
                    .filter(dep -> project.getDependencies().stream()
                            .anyMatch(d -> dep.getGroupId().equals(d.getGroupId())
                                    && dep.getArtifactId().equals(d.getArtifactId())
                                    && matchingScopes.contains(d.getScope() != null ? d.getScope() : "compile")))
                    .collect(Collectors.toList());
        }

        /**
         * Expands a lifecycle dependency scope to the set of artifact scopes that
         * contribute to it for build ordering purposes.
         */
        private static Set<String> expandScope(String scope) {
            return switch (scope) {
                case "compile" -> Set.of("compile", "provided", "system");
                case "runtime" -> Set.of("compile", "runtime");
                case "test" -> Set.of("compile", "provided", "system", "runtime", "test");
                case "test-only" -> Set.of("test");
                default -> Set.of(scope);
            };
        }

        protected BuildPlan computeForkPlan(BuildStep step, MojoExecution execution, BuildPlan buildPlan) {
            MojoDescriptor mojoDescriptor = execution.getMojoDescriptor();
            PluginDescriptor pluginDescriptor = mojoDescriptor.getPluginDescriptor();
            String forkedGoal = mojoDescriptor.getExecuteGoal();
            String phase = mojoDescriptor.getExecutePhase();
            // We have a fork goal
            if (forkedGoal != null && !forkedGoal.isEmpty()) {
                MojoDescriptor forkedMojoDescriptor = pluginDescriptor.getMojo(forkedGoal);
                if (forkedMojoDescriptor == null) {
                    throw new MavenException(new MojoNotFoundException(forkedGoal, pluginDescriptor));
                }

                List<MavenProject> toFork = new ArrayList<>();
                toFork.add(step.project);
                if (mojoDescriptor.isAggregator() && step.project.getCollectedProjects() != null) {
                    toFork.addAll(step.project.getCollectedProjects());
                }

                BuildPlan plan = new BuildPlan();
                for (MavenProject project : toFork) {
                    BuildStep st = new BuildStep(forkedGoal, project, null, step.generation);
                    MojoExecution mojoExecution = new MojoExecution(forkedMojoDescriptor, forkedGoal);
                    st.addMojo(mojoExecution, 0);
                    Map<String, BuildStep> n = new HashMap<>();
                    n.put(forkedGoal, st);
                    plan.addProject(project, n);
                }

                for (BuildStep astep : plan.allSteps().toList()) {
                    for (MojoExecution aexecution : astep.executions().toList()) {
                        plan = computeForkPlan(astep, aexecution, plan);
                    }
                }

                return plan;

            } else if (phase != null && !phase.isEmpty()) {
                String forkedLifecycle = mojoDescriptor.getExecuteLifecycle();
                Lifecycle lifecycle;
                if (forkedLifecycle != null && !forkedLifecycle.isEmpty()) {
                    org.apache.maven.api.plugin.descriptor.lifecycle.Lifecycle lifecycleOverlay;
                    try {
                        lifecycleOverlay = pluginDescriptor.getLifecycleMapping(forkedLifecycle);
                    } catch (IOException | XMLStreamException e) {
                        throw new MavenException(new PluginDescriptorParsingException(
                                pluginDescriptor.getPlugin(), pluginDescriptor.getSource(), e));
                    }
                    if (lifecycleOverlay == null) {
                        Optional<Lifecycle> lf =
                                lifecycles.lookup(forkedLifecycle).map(BuildPlanExecutor.this::applyProcessors);
                        if (lf.isPresent()) {
                            lifecycle = lf.get();
                        } else {
                            throw new MavenException(new LifecycleNotFoundException(forkedLifecycle));
                        }
                    } else {
                        lifecycle = new PluginLifecycle(lifecycleOverlay, pluginDescriptor);
                    }
                } else {
                    if (execution.getLifecyclePhase() != null) {
                        String n = execution.getLifecyclePhase();
                        String phaseName = n.startsWith(BEFORE)
                                ? n.substring(BEFORE.length())
                                : n.startsWith(AFTER) ? n.substring(AFTER.length()) : n;
                        lifecycle = BuildPlanExecutor.this.processedLifecycles().stream()
                                .filter(l -> l.allPhases().anyMatch(p -> phaseName.equals(p.name())))
                                .findFirst()
                                .orElse(null);
                        if (lifecycle == null) {
                            throw new IllegalStateException();
                        }
                    } else {
                        lifecycle = BuildPlanExecutor.this.applyProcessors(lifecycles.require(Lifecycle.DEFAULT));
                    }
                }

                String resolvedPhase = getResolvedPhase(lifecycle, phase);

                Map<MavenProject, List<MavenProject>> map = Collections.singletonMap(
                        step.project, plan.getAllProjects().get(step.project));
                BuildPlan forkedPlan = calculateLifecycleMappings(map, lifecycle, resolvedPhase, step.generation);
                forkedPlan.then(buildPlan);
                return forkedPlan;
            } else {
                return buildPlan;
            }
        }

        private String getResolvedPhase(Lifecycle lifecycle, String phase) {
            return lifecycle.aliases().stream()
                    .filter(a -> phase.equals(a.v3Phase()))
                    .findFirst()
                    .map(Lifecycle.Alias::v4Phase)
                    .orElse(phase);
        }

        private String getResolvedPhase(String phase) {
            return BuildPlanExecutor.this.processedLifecycles().stream()
                    .flatMap(l -> l.aliases().stream())
                    .filter(a -> phase.equals(a.v3Phase()))
                    .findFirst()
                    .map(Lifecycle.Alias::v4Phase)
                    .orElse(phase);
        }

        /**
         * Handles build errors by recording the error, notifying listeners, and updating the ReactorBuildStatus
         * based on the reactor failure behavior.
         * <p>
         * This method works in conjunction with the filtering in executePlan():
         * - For FAIL_FAST: Sets ReactorBuildStatus to halted, which causes executePlan to only process after:* steps
         * - For FAIL_AT_END: Blacklists the project and its dependents, which causes executePlan to skip them
         * - For FAIL_NEVER: Does nothing special, allowing all projects to continue building
         * <p>
         * Note: TEARDOWN steps are not executed for failed or blacklisted projects, as they're designed for
         * successful project completions.
         *
         * @param buildContext The reactor context
         * @param session The Maven session
         * @param mavenProject The project that failed
         * @param t The exception that caused the failure, possibly a wrapper around several failures
         * @param fatal Whether the failure must halt the build. This cannot be read off {@code t}, because a
         *              wrapper around several failures hides what is inside it. See {@link #isFatal(List)}.
         */
        protected void handleBuildError(
                final ReactorContext buildContext,
                final MavenSession session,
                final MavenProject mavenProject,
                Throwable t,
                boolean fatal) {
            // record the error and mark the project as failed
            Clock clock = getClock(mavenProject);
            buildContext.getResult().addException(t);
            buildContext
                    .getResult()
                    .addBuildSummary(new BuildFailure(mavenProject, clock.execTime(), clock.wallTime(), t));

            // notify listeners about "soft" project build failures only
            if (!fatal && t instanceof Exception exception) {
                eventCatapult.fire(ExecutionEvent.Type.ProjectFailed, session, null, exception);
            }

            // reactor failure modes
            if (fatal) {
                // fail fast on RuntimeExceptions, Errors and "other" Throwables
                // assume these are system errors and further build is meaningless
                buildContext.getReactorBuildStatus().halt();
            } else if (MavenExecutionRequest.REACTOR_FAIL_NEVER.equals(session.getReactorFailureBehavior())) {
                // continue the build
            } else if (MavenExecutionRequest.REACTOR_FAIL_AT_END.equals(session.getReactorFailureBehavior())) {
                // continue the build but ban all projects that depend on the failed one
                buildContext.getReactorBuildStatus().blackList(mavenProject);
            } else if (MavenExecutionRequest.REACTOR_FAIL_FAST.equals(session.getReactorFailureBehavior())) {
                buildContext.getReactorBuildStatus().halt();
            } else {
                logger.error("invalid reactor failure behavior {}", session.getReactorFailureBehavior());
                buildContext.getReactorBuildStatus().halt();
            }
        }

        public BuildPlan calculateMojoExecutions(Map<MavenProject, List<MavenProject>> projects, List<Task> tasks) {
            BuildPlan buildPlan = new BuildPlan(projects);

            for (Task task : tasks) {
                Map<MavenProject, MojoDescriptor> goalDescriptors = new LinkedHashMap<>();
                if (task instanceof GoalTask) {
                    for (MavenProject project : projects.keySet()) {
                        goalDescriptors.put(project, getMojoDescriptor(project, task.getValue()));
                    }
                }

                boolean cleanBoundary = isCleanBoundary(task, goalDescriptors.values());
                if (cleanBoundary) {
                    generation++;
                    afterBoundary = true;
                } else if (afterBoundary) {
                    generation++;
                    afterBoundary = false;
                }
                int taskGeneration = generation;

                BuildPlan step;

                if (task instanceof GoalTask) {
                    String pluginGoal = task.getValue();

                    String executionId = "default-cli";
                    int executionIdx = pluginGoal.indexOf('@');
                    if (executionIdx > 0) {
                        executionId = pluginGoal.substring(executionIdx + 1);
                    }

                    step = new BuildPlan();
                    for (Map.Entry<MavenProject, MojoDescriptor> entry : goalDescriptors.entrySet()) {
                        MavenProject project = entry.getKey();
                        BuildStep st = new BuildStep(pluginGoal, project, null, taskGeneration);
                        MojoDescriptor mojoDescriptor = entry.getValue();
                        MojoExecution mojoExecution =
                                new MojoExecution(mojoDescriptor, executionId, MojoExecution.Source.CLI);
                        st.addMojo(mojoExecution, 0);
                        Map<String, BuildStep> n = new HashMap<>();
                        n.put(pluginGoal, st);
                        step.addProject(project, n);
                    }
                } else if (task instanceof LifecycleTask) {
                    String lifecyclePhase = task.getValue();

                    step = calculateLifecycleMappings(projects, lifecyclePhase, taskGeneration);

                } else {
                    throw new IllegalStateException("unexpected task " + task);
                }

                if (cleanBoundary) {
                    step.markCleanBoundaryGeneration(taskGeneration);
                }
                buildPlan.then(step);
            }

            return buildPlan;
        }

        private boolean isCleanBoundary(Task task, Collection<MojoDescriptor> goalDescriptors) {
            if (task instanceof GoalTask) {
                return goalDescriptors.stream().anyMatch(BuildPlanExecutor::isCleanMojo);
            }
            if (task instanceof LifecycleTask) {
                String resolvedPhase = getResolvedPhase(task.getValue());
                if (resolvedPhase.startsWith(BEFORE)) {
                    return false;
                }
                String mainPhase = resolvedPhase.startsWith(AFTER)
                        ? resolvedPhase.substring(AFTER.length())
                        : resolvedPhase.startsWith(AT) ? resolvedPhase.substring(AT.length()) : resolvedPhase;
                return BuildPlanExecutor.this.processedLifecycles().stream()
                        .filter(lifecycle -> Lifecycle.CLEAN.equals(lifecycle.id()))
                        .anyMatch(lifecycle -> lifecycle.allPhases().anyMatch(phase -> mainPhase.equals(phase.name())));
            }
            return false;
        }

        private MojoDescriptor getMojoDescriptor(MavenProject project, Plugin plugin, String goal) {
            try {
                return mavenPluginManager.getMojoDescriptor(
                        plugin, goal, project.getRemotePluginRepositories(), session.getRepositorySession());
            } catch (MavenException e) {
                throw e;
            } catch (Exception e) {
                throw new MavenException(e);
            }
        }

        private MojoDescriptor getMojoDescriptor(MavenProject project, String task) {
            try {
                return mojoDescriptorCreator.getMojoDescriptor(task, session, project);
            } catch (MavenException e) {
                throw e;
            } catch (Exception e) {
                throw new MavenException(e);
            }
        }

        public BuildPlan calculateLifecycleMappings(
                Map<MavenProject, List<MavenProject>> projects, String lifecyclePhase) {
            return calculateLifecycleMappings(projects, lifecyclePhase, generation);
        }

        BuildPlan calculateLifecycleMappings(
                Map<MavenProject, List<MavenProject>> projects, String lifecyclePhase, int generation) {

            String resolvedPhase = getResolvedPhase(lifecyclePhase);
            String mainPhase = resolvedPhase.startsWith(BEFORE)
                    ? resolvedPhase.substring(BEFORE.length())
                    : resolvedPhase.startsWith(AFTER)
                            ? resolvedPhase.substring(AFTER.length())
                            : resolvedPhase.startsWith(AT) ? resolvedPhase.substring(AT.length()) : resolvedPhase;

            /*
             * Determine the lifecycle that corresponds to the given phase.
             */
            Lifecycle lifecycle = BuildPlanExecutor.this.processedLifecycles().stream()
                    .filter(l -> l.allPhases().anyMatch(p -> mainPhase.equals(p.name())))
                    .findFirst()
                    .orElse(null);

            if (lifecycle == null) {
                throw new MavenException(new LifecyclePhaseNotFoundException(
                        "Unknown lifecycle phase \"" + lifecyclePhase
                                + "\". You must specify a valid lifecycle phase"
                                + " or a goal in the format <plugin-prefix>:<goal> or"
                                + " <plugin-group-id>:<plugin-artifact-id>[:<plugin-version>]:<goal>. Available lifecycle phases are: "
                                + BuildPlanExecutor.this.processedLifecycles().stream()
                                        .flatMap(l -> l.allPhases().map(Lifecycle.Phase::name))
                                        .collect(Collectors.joining(", "))
                                + ".",
                        lifecyclePhase));
            }

            return calculateLifecycleMappings(projects, lifecycle, resolvedPhase, generation);
        }

        public BuildPlan calculateLifecycleMappings(
                Map<MavenProject, List<MavenProject>> projects, Lifecycle lifecycle, String lifecyclePhase) {
            return calculateLifecycleMappings(projects, lifecycle, lifecyclePhase, generation);
        }

        BuildPlan calculateLifecycleMappings(
                Map<MavenProject, List<MavenProject>> projects,
                Lifecycle lifecycle,
                String lifecyclePhase,
                int generation) {
            BuildPlan plan = new BuildPlan(projects);

            for (MavenProject project : projects.keySet()) {
                // For each phase, create and sequence the pre, run and post steps
                Map<String, BuildStep> steps = lifecycle
                        .allPhases()
                        .flatMap(phase -> {
                            BuildStep a = new BuildStep(BEFORE + phase.name(), project, phase, generation);
                            BuildStep b = new BuildStep(phase.name(), project, phase, generation);
                            BuildStep c = new BuildStep(AFTER + phase.name(), project, phase, generation);
                            b.executeAfterUnchecked(a);
                            c.executeAfterUnchecked(b);
                            return Stream.of(a, b, c);
                        })
                        .collect(Collectors.toMap(n -> n.name, n -> n));
                // for each phase, make sure children phases are executed between before and after steps
                lifecycle
                        .allPhases()
                        .forEach(phase -> phase.phases().forEach(child -> {
                            steps.get(BEFORE + child.name()).executeAfterUnchecked(steps.get(BEFORE + phase.name()));
                            steps.get(AFTER + phase.name()).executeAfterUnchecked(steps.get(AFTER + child.name()));
                        }));
                // for each phase, create links between this project phases
                lifecycle.allPhases().forEach(phase -> {
                    phase.links().stream()
                            .filter(l -> l.pointer().type() == Lifecycle.Pointer.Type.PROJECT)
                            .forEach(link -> {
                                String n1 = phase.name();
                                String n2 = link.pointer().phase();
                                if (link.kind() == Lifecycle.Link.Kind.AFTER) {
                                    steps.get(BEFORE + n1).executeAfterUnchecked(steps.get(AFTER + n2));
                                } else {
                                    steps.get(BEFORE + n2).executeAfterUnchecked(steps.get(AFTER + n1));
                                }
                            });
                });

                // Only keep mojo executions before the end phase
                String endPhase = lifecyclePhase.startsWith(BEFORE) || lifecyclePhase.startsWith(AFTER)
                        ? lifecyclePhase
                        : lifecyclePhase.startsWith(AT)
                                ? lifecyclePhase.substring(AT.length())
                                : AFTER + lifecyclePhase;
                Set<BuildStep> toKeep = steps.get(endPhase).allPredecessors().collect(Collectors.toSet());
                toKeep.addAll(toKeep.stream()
                        .filter(s -> s.name.startsWith(BEFORE))
                        .map(s -> steps.get(AFTER + s.name.substring(BEFORE.length())))
                        .toList());
                steps.values().stream().filter(n -> !toKeep.contains(n)).forEach(BuildStep::skip);

                plan.addProject(project, steps);
            }

            // Create inter project dependencies
            plan.allSteps().filter(step -> step.phase != null).forEach(step -> {
                Lifecycle.Phase phase = step.phase;
                MavenProject project = step.project;
                phase.links().stream().forEach(link -> {
                    BuildStep before = plan.requiredStep(project, BEFORE + phase.name(), generation);
                    BuildStep after = plan.requiredStep(project, AFTER + phase.name(), generation);
                    Lifecycle.Pointer pointer = link.pointer();
                    String n2 = pointer.phase();
                    if (pointer instanceof Lifecycle.DependenciesPointer) {
                        // For dependencies: ensure current project's phase starts after dependency's phase completes
                        // Example: project's compile starts after dependency's package completes
                        String scope = ((Lifecycle.DependenciesPointer) pointer).scope();
                        filterByScope(project, projects.get(project), scope)
                                .forEach(p ->
                                        plan.step(p, AFTER + n2, generation).ifPresent(before::executeAfterUnchecked));
                    } else if (pointer instanceof Lifecycle.ChildrenPointer) {
                        // For children: ensure bidirectional phase coordination
                        project.getCollectedProjects().forEach(p -> {
                            // 1. Child's phase start waits for parent's phase start
                            plan.step(p, BEFORE + n2, generation).ifPresent(before::executeBeforeUnchecked);
                            // 2. Parent's phase completion waits for child's phase completion
                            plan.step(p, AFTER + n2, generation).ifPresent(after::executeAfterUnchecked);
                        });
                    }
                });
            });

            // Eagerly resolve all non-reactor plugins in parallel
            Map<String, MavenProject> reactorGavs =
                    projects.keySet().stream().collect(Collectors.toMap(BuildPlanExecutor::gav, p -> p));
            List<Runnable> toResolve = new ArrayList<>();
            projects.keySet()
                    .forEach(project -> project.getBuild().getPlugins().forEach(plugin -> {
                        if (reactorGavs.get(gav(plugin)) == null) {
                            toResolve.add(() -> resolvePlugin(session, project.getRemotePluginRepositories(), plugin));
                        }
                    }));
            toResolve.parallelStream().forEach(Runnable::run);

            // Keep track of phase aliases
            lifecycle.aliases().forEach(alias -> plan.aliases().put(alias.v3Phase(), alias.v4Phase()));

            return plan;
        }

        private Optional<BuildStep> stepAtOrBeforeGeneration(MavenProject project, String name, int generation) {
            Optional<BuildStep> exact = plan.step(project, name, generation);
            if (exact.isPresent()) {
                return exact;
            }
            return plan.steps(project)
                    .filter(step -> name.equals(step.name) && step.generation <= generation)
                    .max(Comparator.comparingInt(step -> step.generation));
        }
    }

    private void resolvePlugin(MavenSession session, List<RemoteRepository> repositories, Plugin plugin) {
        try {
            mavenPluginManager.getPluginDescriptor(plugin, repositories, session.getRepositorySession());
        } catch (Exception e) {
            throw new MavenException(e);
        }
    }

    private static String gav(MavenProject p) {
        return p.getGroupId() + ":" + p.getArtifactId() + ":" + p.getVersion();
    }

    private static String gav(Plugin p) {
        return p.getGroupId() + ":" + p.getArtifactId() + ":" + p.getVersion();
    }

    /**
     * Post-processes the effective configuration for the specified mojo execution. This step discards all parameters
     * from the configuration that are not applicable to the mojo and injects the default values for any missing
     * parameters.
     *
     * @param mojoExecution The mojo execution whose configuration should be finalized, must not be {@code null}.
     */
    private void finalizeMojoConfiguration(MojoExecution mojoExecution) {
        MojoDescriptor mojoDescriptor = mojoExecution.getMojoDescriptor();

        XmlNode executionConfiguration = mojoExecution.getConfiguration() != null
                ? mojoExecution.getConfiguration().getDom()
                : null;
        if (executionConfiguration == null) {
            executionConfiguration = XmlNode.newInstance("configuration");
        }

        XmlNode defaultConfiguration = getMojoConfiguration(mojoDescriptor);

        List<XmlNode> children = new ArrayList<>();
        if (mojoDescriptor.getParameters() != null) {
            for (Parameter parameter : mojoDescriptor.getParameters()) {
                XmlNode parameterConfiguration = executionConfiguration.child(parameter.getName());

                if (parameterConfiguration == null) {
                    parameterConfiguration = executionConfiguration.child(parameter.getAlias());
                }

                XmlNode parameterDefaults = defaultConfiguration.child(parameter.getName());

                if (parameterConfiguration != null) {
                    parameterConfiguration = XmlService.merge(parameterConfiguration, parameterDefaults, Boolean.TRUE);
                } else {
                    parameterConfiguration = parameterDefaults;
                }

                if (parameterConfiguration != null) {
                    Map<String, String> attributes = new HashMap<>(parameterConfiguration.attributes());

                    String attributeForImplementation = parameterConfiguration.attribute("implementation");
                    String parameterForImplementation = parameter.getImplementation();
                    if ((attributeForImplementation == null || attributeForImplementation.isEmpty())
                            && ((parameterForImplementation != null) && !parameterForImplementation.isEmpty())) {
                        attributes.put("implementation", parameter.getImplementation());
                    }

                    parameterConfiguration = XmlNode.newInstance(
                            parameter.getName(),
                            parameterConfiguration.value(),
                            attributes,
                            parameterConfiguration.children(),
                            parameterConfiguration.inputLocation());

                    children.add(parameterConfiguration);
                }
            }
        }
        XmlNode finalConfiguration = XmlNode.newInstance("configuration", children);

        mojoExecution.setConfiguration(finalConfiguration);
    }

    private XmlNode getMojoConfiguration(MojoDescriptor mojoDescriptor) {
        if (mojoDescriptor.isV4Api()) {
            return MojoDescriptorCreator.convert(mojoDescriptor.getMojoDescriptorV4());
        } else {
            return MojoDescriptorCreator.convert(mojoDescriptor).getDom();
        }
    }

    private MojoExecutionConfigurator mojoExecutionConfigurator(MojoExecution mojoExecution) {
        String configuratorId = mojoExecution.getMojoDescriptor().getComponentConfigurator();
        if (configuratorId == null) {
            configuratorId = "default";
        }

        MojoExecutionConfigurator mojoExecutionConfigurator = mojoExecutionConfigurators.get(configuratorId);

        if (mojoExecutionConfigurator == null) {
            //
            // The plugin has a custom component configurator but does not have a custom mojo execution configurator
            // so fall back to the default mojo execution configurator.
            //
            mojoExecutionConfigurator = mojoExecutionConfigurators.get("default");
        }
        return mojoExecutionConfigurator;
    }

    public static void attachToThread(MavenProject currentProject) {
        ClassRealm projectRealm = currentProject.getClassRealm();
        if (projectRealm != null) {
            Thread.currentThread().setContextClassLoader(projectRealm);
        }
    }

    protected static class Clock {
        Instant start;
        Instant end;
        Instant resumed;
        Duration exec = Duration.ZERO;

        protected void start() {
            if (start == null) {
                start = MonotonicClock.now();
                resumed = start;
            } else {
                resumed = MonotonicClock.now();
            }
        }

        protected void stop() {
            end = MonotonicClock.now();
            exec = exec.plus(Duration.between(resumed, end));
        }

        protected Duration wallTime() {
            return start != null && end != null ? Duration.between(start, end) : Duration.ZERO;
        }

        protected Duration execTime() {
            return exec;
        }
    }
}
