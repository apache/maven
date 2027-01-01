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

import java.util.List;

import org.apache.maven.api.services.MessageBuilderFactory;
import org.apache.maven.api.xml.XmlNode;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.lifecycle.DefaultLifecycles;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.BuildPluginManager;
import org.apache.maven.plugin.DefaultMojosExecutionStrategy;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.DefaultSessionData;
import org.eclipse.aether.RepositorySystemSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompletedMojoExecutionsTest {
    private final PluginDescriptor plugin = new PluginDescriptor();

    CompletedMojoExecutionsTest() {
        Plugin model = new Plugin();
        model.setGroupId("test");
        model.setArtifactId("test-plugin");
        model.setVersion("1");
        plugin.setGroupId(model.getGroupId());
        plugin.setArtifactId(model.getArtifactId());
        plugin.setVersion(model.getVersion());
        plugin.setPlugin(model);
    }

    @Test
    void externalCallerReusesCompletedGoalOnlyInItsProjectAndSession() throws Exception {
        MavenSession session = session();
        MojoDescriptor target = descriptor("target");
        plugin.addMojo(target);
        MojoDescriptor report = descriptor("report");
        report.setExecuteGoal("target");
        var planner = new DefaultLifecycleExecutionPlanCalculator(null, new DefaultLifecycles(), null, null);

        MojoExecution first = new MojoExecution(report);
        planner.calculateForkedExecutions(first, session);
        String projectId = "test:project:1";
        MojoExecution completed = first.getForkedExecutions().get(projectId).get(0);
        // A fork's project can have the same coordinates and a different model.
        MavenProject clone = session.getCurrentProject().clone();
        var forkHistory = CompletedMojoExecutions.forProject(session, clone);
        forkHistory.record(completed);
        assertTrue(forkHistory.remaining(List.of(completed)).isEmpty());
        MojoExecution second = new MojoExecution(report);
        planner.calculateForkedExecutions(second, session);
        assertEquals(1, second.getForkedExecutions().get(projectId).size());

        executor().execute(session, List.of(completed));
        planner.calculateForkedExecutions(second, session);
        assertTrue(second.getForkedExecutions().isEmpty());

        planner.calculateForkedExecutions(second, session());
        assertEquals(1, second.getForkedExecutions().get(projectId).size());
    }

    @Test
    void changedConfigurationKeepsTheRestOfTheFork() {
        var history = new CompletedMojoExecutions();
        var compile = execution("compile", "default", "normal");
        var test = execution("test", "default", "normal");
        var instrument = execution("compile", "default", "instrumented");
        history.record(compile);
        history.record(test);

        assertEquals(List.of(), history.remaining(List.of(compile, test)));
        assertEquals(List.of(compile), history.remaining(List.of(test, compile)));
        assertEquals(List.of(test), history.remaining(List.of(test, test)));
        assertEquals(List.of(instrument, test), history.remaining(List.of(instrument, test)));
        var anotherBinding = execution("compile", "second-binding", "normal");
        assertEquals(List.of(anotherBinding), history.remaining(List.of(compile, anotherBinding)));
    }

    @Test
    void lifecyclePhaseDoesNotChangeExecutionIdentity() {
        var history = new CompletedMojoExecutions();
        var completed = execution("resources", "default-resources", "normal");
        completed.setLifecyclePhase("process-resources");
        var forked = execution("resources", "default-resources", "normal");
        forked.setLifecyclePhase("after:resources");

        history.record(completed);
        assertTrue(history.remaining(List.of(forked)).isEmpty());

        // A different binding must still execute, even when the goal and configuration match.
        var anotherBinding = execution("resources", "custom-resources", "normal");
        anotherBinding.setLifecyclePhase("after:resources");
        assertEquals(List.of(anotherBinding), history.remaining(List.of(anotherBinding)));

        // Starting the same goal under another phase invalidates its earlier completion.
        history.started(forked);
        assertEquals(List.of(forked), history.remaining(List.of(forked)));
    }

    @Test
    void cleanInvalidatesPriorResults() {
        var history = new CompletedMojoExecutions();
        var compile = execution("compile", "default", "normal");
        history.record(compile);
        var clean = execution("clean", "default-clean", "normal");
        clean.setLifecyclePhase("clean");
        history.started(clean);
        assertEquals(List.of(compile), history.remaining(List.of(compile)));
        history.record(clean);
        assertEquals(List.of(clean), history.remaining(List.of(clean)));
    }

    @Test
    void startedExecutionIsIneligibleUntilItCompletes() {
        var history = new CompletedMojoExecutions();
        var compile = execution("compile", "default", "normal");
        history.record(compile);
        history.started(compile);
        assertEquals(List.of(compile), history.remaining(List.of(compile)));
        history.record(compile);
        assertTrue(history.remaining(List.of(compile)).isEmpty());
    }

    @Test
    void skippedGoalDoesNotSatisfyALaterFork() throws Exception {
        MavenSession session = session();
        session.getRequest().setOffline(true);
        MojoDescriptor target = descriptor("target");
        target.setOnlineRequired(true);
        plugin.addMojo(target);
        MojoDescriptor report = descriptor("report");
        report.setExecuteGoal("target");
        var planner = new DefaultLifecycleExecutionPlanCalculator(null, new DefaultLifecycles(), null, null);
        var fork = new MojoExecution(report);
        planner.calculateForkedExecutions(fork, session);
        executor().execute(session, fork.getForkedExecutions().get("test:project:1"));
        planner.calculateForkedExecutions(fork, session);
        assertEquals(1, fork.getForkedExecutions().get("test:project:1").size());
    }

    private static MojoExecutor executor() {
        return new MojoExecutor(
                mock(BuildPluginManager.class),
                mock(MavenPluginManager.class),
                mock(LifecycleDependencyResolver.class),
                mock(ExecutionEventCatapult.class),
                DefaultMojosExecutionStrategy::new,
                mock(MessageBuilderFactory.class));
    }

    private MojoExecution execution(String goal, String id, String mode) {
        MojoExecution execution = new MojoExecution(descriptor(goal), id);
        execution.setConfiguration(XmlNode.newInstance("configuration", List.of(XmlNode.newInstance("mode", mode))));
        return execution;
    }

    private MojoDescriptor descriptor(String goal) {
        var descriptor = new MojoDescriptor();
        descriptor.setPluginDescriptor(plugin);
        descriptor.setGoal(goal);
        return descriptor;
    }

    private static MavenSession session() {
        RepositorySystemSession repository = mock(RepositorySystemSession.class);
        when(repository.getData()).thenReturn(new DefaultSessionData());
        var session =
                new MavenSession(repository, new DefaultMavenExecutionRequest(), new DefaultMavenExecutionResult());
        var project = new MavenProject();
        project.setGroupId("test");
        project.setArtifactId("project");
        project.setVersion("1");
        session.setProjects(List.of(project));
        session.setCurrentProject(project);
        return session;
    }
}
