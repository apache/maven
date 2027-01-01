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
package org.apache.maven.lifecycle.internal;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import org.apache.maven.execution.BuildSuccess;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;

/** Runs explicitly bound reactor goals around the selected project build. */
@Named
@Singleton
public class ReactorLifecycleHooks {
    private final ReactorHookPhases hookPhases;

    private final LifecycleExecutionPlanCalculator executionPlanCalculator;
    private final LifecyclePluginResolver pluginResolver;
    private final MojoExecutor mojoExecutor;

    @Inject
    public ReactorLifecycleHooks(
            LifecycleExecutionPlanCalculator executionPlanCalculator,
            LifecyclePluginResolver pluginResolver,
            MojoExecutor mojoExecutor,
            ReactorHookPhases hookPhases) {
        this.executionPlanCalculator = executionPlanCalculator;
        this.pluginResolver = pluginResolver;
        this.mojoExecutor = mojoExecutor;
        this.hookPhases = hookPhases;
    }

    @FunctionalInterface
    public interface Build {
        void execute() throws Exception;
    }

    public void execute(MavenSession session, List<TaskSegment> taskSegments, Build build) throws Exception {
        MavenProject root = findRoot(session, taskSegments);
        if (root == null) {
            build.execute();
            return;
        }

        List<MojoExecution> before = new ArrayList<>();
        List<MojoExecution> after = new ArrayList<>();
        collectHooks(root, before, after);
        if (before.isEmpty() && after.isEmpty()) {
            build.execute();
            return;
        }

        MavenSession hookSession = session.clone();
        hookSession.setCurrentProject(root);
        pluginResolver.resolveMissingPluginVersions(root, hookSession);
        runHooks(hookSession, root, before);
        build.execute();
        if (selectedBuildSucceeded(session, root)) {
            runHooks(hookSession, root, after);
        }
    }

    private void collectHooks(MavenProject root, List<MojoExecution> before, List<MojoExecution> after) {
        for (Plugin plugin : root.getBuildPlugins()) {
            for (PluginExecution execution : plugin.getExecutions()) {
                String phase = execution.getPhase();
                if (!hookPhases.isReactorHookPhase(phase) || !declaredAtRoot(root, execution)) {
                    continue;
                }
                List<MojoExecution> hooks = hookPhases.isBeforeReactor(phase) ? before : after;
                for (String goal : execution.getGoals()) {
                    MojoExecution mojo = new MojoExecution(plugin, goal, execution.getId());
                    mojo.setLifecyclePhase(phase);
                    hooks.add(mojo);
                }
            }
        }
    }

    private boolean selectedBuildSucceeded(MavenSession session, MavenProject root) {
        return !session.getResult().hasExceptions()
                && session.getProjects().stream().allMatch(project -> {
                    var summary = session.getResult().getBuildSummary(project);
                    // The root may have no project work apart from these hooks.
                    return summary instanceof BuildSuccess || (project == root && summary == null);
                });
    }

    private MavenProject findRoot(MavenSession session, List<TaskSegment> taskSegments) {
        String builder = session.getRequest().getBuilderId();
        if ((!"concurrent".equals(builder) && !"multithreaded".equals(builder) && !"singlethreaded".equals(builder))
                || taskSegments.size() != 1
                || session.getAllProjects() == null) {
            return null;
        }
        List<Task> tasks = taskSegments.get(0).getTasks();
        if (tasks.size() != 1 || !(tasks.get(0) instanceof LifecycleTask task) || !"package".equals(task.getValue())) {
            return null;
        }
        return session.getAllProjects().stream()
                .filter(MavenProject::isExecutionRoot)
                .findFirst()
                .orElse(null);
    }

    private boolean declaredAtRoot(MavenProject root, PluginExecution execution) {
        InputLocation phase = execution.getLocation("phase");
        return phase != null
                && phase.getSource() != null
                && root.getFile() != null
                && root.getFile()
                        .toPath()
                        .toUri()
                        .toString()
                        .equals(phase.getSource().getLocation());
    }

    private void runHooks(MavenSession session, MavenProject root, List<MojoExecution> hooks) throws Exception {
        if (hooks.isEmpty()) {
            return;
        }
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try {
            if (root.getClassRealm() != null) {
                thread.setContextClassLoader(root.getClassRealm());
            }
            for (MojoExecution hook : hooks) {
                executionPlanCalculator.setupMojoExecution(session, root, hook, new HashSet<>());
            }
            mojoExecutor.execute(session, hooks);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }
}
