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
package org.apache.maven.lifecycle.internal.builder.singlethreaded;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.stream.StreamSupport;

import org.apache.maven.execution.BuildSuccess;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.lifecycle.internal.LifecycleModuleBuilder;
import org.apache.maven.lifecycle.internal.LifecycleModuleBuilder.DeferredRootBuild;
import org.apache.maven.lifecycle.internal.LifecycleTask;
import org.apache.maven.lifecycle.internal.ProjectBuildList;
import org.apache.maven.lifecycle.internal.ProjectSegment;
import org.apache.maven.lifecycle.internal.ReactorBuildStatus;
import org.apache.maven.lifecycle.internal.ReactorContext;
import org.apache.maven.lifecycle.internal.ReactorLifecycleHooks;
import org.apache.maven.lifecycle.internal.RootAggregatorExecutionPlan;
import org.apache.maven.lifecycle.internal.TaskSegment;
import org.apache.maven.lifecycle.internal.builder.Builder;
import org.apache.maven.project.MavenProject;

/**
 * <p>
 * A {@link Builder} encapsulates a strategy for building a set of Maven projects. The default strategy in Maven builds
 * the projects serially, but a {@link Builder} can employ any type of concurrency model to build the projects.
 * <p>
 * If the reactor root binds root aggregators to a deferred phase, the root is built in two halves: its ordinary work
 * before all other projects, its deferred aggregators after them.
 */
@Named("singlethreaded")
@Singleton
public class SingleThreadedBuilder implements Builder {
    private final LifecycleModuleBuilder lifecycleModuleBuilder;
    private final ReactorLifecycleHooks reactorHooks;

    @Inject
    public SingleThreadedBuilder(LifecycleModuleBuilder lifecycleModuleBuilder, ReactorLifecycleHooks reactorHooks) {
        this.lifecycleModuleBuilder = lifecycleModuleBuilder;
        this.reactorHooks = reactorHooks;
    }

    @Override
    public void build(
            MavenSession session,
            ReactorContext reactorContext,
            ProjectBuildList projectBuilds,
            List<TaskSegment> taskSegments,
            ReactorBuildStatus reactorBuildStatus)
            throws ExecutionException, InterruptedException {
        try {
            reactorHooks.execute(
                    session,
                    taskSegments,
                    () -> buildProjects(session, reactorContext, projectBuilds, taskSegments, reactorBuildStatus));
        } catch (ExecutionException | InterruptedException e) {
            throw e;
        } catch (Exception e) {
            throw new ExecutionException(e);
        }
    }

    private void buildProjects(
            MavenSession session,
            ReactorContext reactorContext,
            ProjectBuildList projectBuilds,
            List<TaskSegment> taskSegments,
            ReactorBuildStatus reactorBuildStatus) {
        // The root segment whose aggregators are deferred, or null for an ordinary build.
        ProjectSegment deferredRoot = canDefer(session, projectBuilds, taskSegments) ? projectBuilds.get(0) : null;
        DeferredRootBuild deferred = null;
        if (deferredRoot != null) {
            try {
                deferred = lifecycleModuleBuilder.buildProjectWithDeferredRootAggregators(
                        session, reactorContext, deferredRoot.getProject(), deferredRoot.getTaskSegment());
            } catch (RuntimeException e) {
                // The module builder already records the failure and halts the reactor.
                return;
            }
        }

        // If the ordinary root work halted the reactor, no other project starts.
        if (deferredRoot == null || !reactorBuildStatus.isHalted()) {
            for (TaskSegment taskSegment : taskSegments) {
                for (ProjectSegment projectBuild : projectBuilds.getByTaskSegment(taskSegment)) {
                    if (projectBuild == deferredRoot) {
                        // Already built above; its deferred aggregators complete below.
                        continue;
                    }
                    try {
                        lifecycleModuleBuilder.buildProject(
                                session, reactorContext, projectBuild.getProject(), taskSegment);
                        if (reactorBuildStatus.isHalted()) {
                            break;
                        }
                    } catch (Exception e) {
                        // buildProject() has already recorded the failure and updated the reactor build status
                        // through BuilderCommon.handleBuildError(); it only rethrows runtime exceptions and errors.
                        break;
                    }
                }
            }
        }

        if (deferred != null) {
            // Build summaries also catch failed or skipped work when fail-never masks exceptions.
            boolean requiredWorkSucceeded = !session.getResult().hasExceptions()
                    && StreamSupport.stream(projectBuilds.spliterator(), false)
                            .filter(projectBuild -> projectBuild != deferredRoot)
                            .allMatch(projectBuild -> session.getResult().getBuildSummary(projectBuild.getProject())
                                    instanceof BuildSuccess);
            try {
                lifecycleModuleBuilder.completeDeferredRootProject(
                        session, reactorContext, deferred, requiredWorkSucceeded);
            } catch (RuntimeException e) {
                // Preserve normal module failure handling without adding the same exception twice.
            }
        }
    }

    /**
     * Tells whether the root aggregators of this build are deferred until all other projects are built. This is the
     * case for a sequential build of one lifecycle task whose reactor root comes first and binds at least one goal to
     * a deferred phase. Multiple tasks and command-line goals keep their existing execution order.
     */
    private static boolean canDefer(
            MavenSession session, ProjectBuildList projectBuilds, List<TaskSegment> taskSegments) {
        if (!"singlethreaded".equals(session.getRequest().getBuilderId())
                || session.getRequest().getDegreeOfConcurrency() != 1
                || taskSegments.size() != 1
                || projectBuilds.isEmpty()) {
            return false;
        }

        TaskSegment segment = taskSegments.get(0);
        if (segment.isAggregating()
                || segment.getTasks().size() != 1
                || !(segment.getTasks().get(0) instanceof LifecycleTask)) {
            return false;
        }

        MavenProject root = session.getTopLevelProject();
        return root != null
                && root.isExecutionRoot()
                && projectBuilds.get(0).getProject() == root
                && projectBuilds.get(0).getTaskSegment() == segment
                && root.getBuildPlugins().stream()
                        .flatMap(plugin -> plugin.getExecutions().stream())
                        .anyMatch(execution ->
                                RootAggregatorExecutionPlan.isDeferredPhase(execution.getPhase(), true, segment)
                                        && !execution.getGoals().isEmpty());
    }
}
