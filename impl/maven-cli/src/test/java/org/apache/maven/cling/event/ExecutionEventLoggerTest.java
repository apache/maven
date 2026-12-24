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
package org.apache.maven.cling.event;

import java.io.File;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.apache.maven.api.MonotonicClock;
import org.apache.maven.execution.BuildFailure;
import org.apache.maven.execution.BuildSuccess;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenExecutionResult;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.execution.ProjectDependencyGraph;
import org.apache.maven.jline.JLineMessageBuilderFactory;
import org.apache.maven.jline.MessageUtils;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.mockito.MockitoSession;
import org.slf4j.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionEventLoggerTest {

    private MockitoSession mockitoSession;

    private Logger logger;
    private ExecutionEventLogger executionEventLogger;
    private final JLineMessageBuilderFactory messageBuilderFactory = new JLineMessageBuilderFactory();

    @BeforeAll
    static void setUp() {
        MessageUtils.setColorEnabled(false);
    }

    @AfterAll
    static void tearDown() {
        MessageUtils.setColorEnabled(true);
    }

    @BeforeEach
    void beforeEach() {
        mockitoSession = Mockito.mockitoSession().startMocking();
        logger = mock(Logger.class);
        when(logger.isInfoEnabled()).thenReturn(true);
        executionEventLogger = new ExecutionEventLogger(messageBuilderFactory, logger);
    }

    @AfterEach
    void afterEach() {
        mockitoSession.finishMocking();
    }

    @Test
    void testProjectStarted() {
        // prepare
        File basedir = new File("").getAbsoluteFile();
        ExecutionEvent event = mock(ExecutionEvent.class);
        MavenProject project = mock(MavenProject.class);
        when(project.getGroupId()).thenReturn("org.apache.maven");
        when(project.getArtifactId()).thenReturn("maven-embedder");
        when(project.getPackaging()).thenReturn("jar");
        when(project.getName()).thenReturn("Apache Maven Embedder");
        when(project.getVersion()).thenReturn("3.5.4-SNAPSHOT");
        when(project.getFile()).thenReturn(new File(basedir, "maven-embedder/pom.xml"));
        when(event.getProject()).thenReturn(project);

        MavenSession session = mock(MavenSession.class);
        when(session.getTopDirectory()).thenReturn(basedir.toPath());
        when(event.getSession()).thenReturn(session);

        // execute
        executionEventLogger.projectStarted(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("------------------< org.apache.maven:maven-embedder >-------------------");
        inOrder.verify(logger).info("Building Apache Maven Embedder 3.5.4-SNAPSHOT");
        inOrder.verify(logger).info(adaptDirSeparator("  from maven-embedder/pom.xml"));
        inOrder.verify(logger).info("--------------------------------[ jar ]---------------------------------");
    }

    @Test
    void testProjectStartedOverflow() {
        // prepare
        File basedir = new File("").getAbsoluteFile();
        ExecutionEvent event = mock(ExecutionEvent.class);
        MavenProject project = mock(MavenProject.class);
        when(project.getGroupId()).thenReturn("org.apache.maven.plugins.overflow");
        when(project.getArtifactId()).thenReturn("maven-project-info-reports-plugin");
        when(project.getPackaging()).thenReturn("maven-plugin");
        when(project.getName()).thenReturn("Apache Maven Project Info Reports Plugin");
        when(project.getVersion()).thenReturn("3.0.0-SNAPSHOT");
        when(event.getProject()).thenReturn(project);
        when(project.getFile()).thenReturn(new File(basedir, "pom.xml"));

        MavenSession session = mock(MavenSession.class);
        when(event.getSession()).thenReturn(session);
        when(session.getTopDirectory()).thenReturn(basedir.toPath());

        // execute
        executionEventLogger.projectStarted(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("--< org.apache.maven.plugins.overflow:maven-project-info-reports-plugin >--");
        inOrder.verify(logger).info("Building Apache Maven Project Info Reports Plugin 3.0.0-SNAPSHOT");
        inOrder.verify(logger).info(adaptDirSeparator("  from pom.xml"));
        inOrder.verify(logger).info("----------------------------[ maven-plugin ]----------------------------");
    }

    @Test
    void testTerminalWidth() {
        // prepare
        ExecutionEvent event = mock(ExecutionEvent.class);
        MavenProject project = mock(MavenProject.class);
        when(project.getGroupId()).thenReturn("org.apache.maven.plugins.overflow");
        when(project.getArtifactId()).thenReturn("maven-project-info-reports-plugin");
        when(project.getPackaging()).thenReturn("maven-plugin");
        when(project.getName()).thenReturn("Apache Maven Project Info Reports Plugin");
        when(project.getVersion()).thenReturn("3.0.0-SNAPSHOT");
        when(event.getProject()).thenReturn(project);

        // default width
        new ExecutionEventLogger(messageBuilderFactory, logger, -1).projectStarted(event);
        verify(logger).info("----------------------------[ maven-plugin ]----------------------------");

        // terminal width: 30
        new ExecutionEventLogger(messageBuilderFactory, logger, 30).projectStarted(event);
        verify(logger).info("------------------[ maven-plugin ]------------------");

        // terminal width: 70
        new ExecutionEventLogger(messageBuilderFactory, logger, 70).projectStarted(event);
        verify(logger).info("-----------------------[ maven-plugin ]-----------------------");

        // terminal width: 110
        new ExecutionEventLogger(messageBuilderFactory, logger, 110).projectStarted(event);
        verify(logger)
                .info(
                        "-------------------------------------------[ maven-plugin ]-------------------------------------------");

        // terminal width: 200
        new ExecutionEventLogger(messageBuilderFactory, logger, 200).projectStarted(event);
        verify(logger)
                .info(
                        "-----------------------------------------------------[ maven-plugin ]-----------------------------------------------------");
    }

    @Test
    void testProjectStartedNoPom() {
        // prepare
        ExecutionEvent event = mock(ExecutionEvent.class);
        MavenProject project = mock(MavenProject.class);
        when(project.getGroupId()).thenReturn("org.apache.maven");
        when(project.getArtifactId()).thenReturn("standalone-pom");
        when(project.getPackaging()).thenReturn("pom");
        when(project.getName()).thenReturn("Maven Stub Project (No POM)");
        when(project.getVersion()).thenReturn("1");
        when(event.getProject()).thenReturn(project);
        when(project.getFile()).thenReturn(null);

        // execute
        executionEventLogger.projectStarted(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("------------------< org.apache.maven:standalone-pom >-------------------");
        inOrder.verify(logger).info("Building Maven Stub Project (No POM) 1");
        inOrder.verify(logger).info("--------------------------------[ pom ]---------------------------------");
    }

    @Test
    void testMultiModuleProjectProgress() {
        // prepare
        MavenProject project1 = generateMavenProject("Apache Maven Embedder 1");
        MavenProject project2 = generateMavenProject("Apache Maven Embedder 2");
        MavenProject project3 = generateMavenProject("Apache Maven Embedder 3");

        MavenSession session = mock(MavenSession.class);
        when(session.getProjects()).thenReturn(List.of(project1, project2, project3));

        ExecutionEvent sessionStartedEvent = mock(ExecutionEvent.class);
        when(sessionStartedEvent.getSession()).thenReturn(session);
        ExecutionEvent projectStartedEvent1 = mock(ExecutionEvent.class);
        when(projectStartedEvent1.getProject()).thenReturn(project1);
        ExecutionEvent projectStartedEvent2 = mock(ExecutionEvent.class);
        when(projectStartedEvent2.getProject()).thenReturn(project2);
        ExecutionEvent projectStartedEvent3 = mock(ExecutionEvent.class);
        when(projectStartedEvent3.getProject()).thenReturn(project3);

        // execute
        executionEventLogger.sessionStarted(sessionStartedEvent);
        executionEventLogger.projectStarted(projectStartedEvent1);
        executionEventLogger.projectStarted(projectStartedEvent2);
        executionEventLogger.projectStarted(projectStartedEvent3);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 1.*\\[1\\/3\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 2.*\\[2\\/3\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 3.*\\[3\\/3\\]"));
    }

    @Test
    void testMultiModuleProjectBuiltAgainKeepsItsNumber() {
        // an aggregator goal on the command line builds the first project once more after the last one (#10291)
        MavenProject project1 = generateMavenProject("Apache Maven Embedder 1");
        MavenProject project2 = generateMavenProject("Apache Maven Embedder 2");
        MavenProject project3 = generateMavenProject("Apache Maven Embedder 3");

        MavenSession session = mock(MavenSession.class);
        when(session.getProjects()).thenReturn(List.of(project1, project2, project3));

        ExecutionEvent sessionStartedEvent = mock(ExecutionEvent.class);
        when(sessionStartedEvent.getSession()).thenReturn(session);
        ExecutionEvent projectStartedEvent1 = mock(ExecutionEvent.class);
        when(projectStartedEvent1.getProject()).thenReturn(project1);
        ExecutionEvent projectStartedEvent2 = mock(ExecutionEvent.class);
        when(projectStartedEvent2.getProject()).thenReturn(project2);
        ExecutionEvent projectStartedEvent3 = mock(ExecutionEvent.class);
        when(projectStartedEvent3.getProject()).thenReturn(project3);

        executionEventLogger.sessionStarted(sessionStartedEvent);
        executionEventLogger.projectStarted(projectStartedEvent1);
        executionEventLogger.projectStarted(projectStartedEvent2);
        executionEventLogger.projectStarted(projectStartedEvent3);
        executionEventLogger.projectStarted(projectStartedEvent1);

        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 1.*\\[1\\/3\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 2.*\\[2\\/3\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 3.*\\[3\\/3\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 1.*\\[1\\/3\\]"));
    }

    @Test
    void testMultiModuleProjectResumeFromProgress() {
        // prepare
        MavenProject project2 = generateMavenProject("Apache Maven Embedder 2");
        MavenProject project3 = generateMavenProject("Apache Maven Embedder 3");

        MavenSession session = mock(MavenSession.class);
        when(session.getProjects()).thenReturn(List.of(project2, project3));

        ExecutionEvent sessionStartedEvent = mock(ExecutionEvent.class);
        when(sessionStartedEvent.getSession()).thenReturn(session);
        ExecutionEvent projectStartedEvent2 = mock(ExecutionEvent.class);
        when(projectStartedEvent2.getProject()).thenReturn(project2);
        ExecutionEvent projectStartedEvent3 = mock(ExecutionEvent.class);
        when(projectStartedEvent3.getProject()).thenReturn(project3);

        // execute
        executionEventLogger.sessionStarted(sessionStartedEvent);
        executionEventLogger.projectStarted(projectStartedEvent2);
        executionEventLogger.projectStarted(projectStartedEvent3);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger, never()).info(matches(".*Apache Maven Embedder 1.*\\[1\\/2\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 2.*\\[1\\/2\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 3.*\\[2\\/2\\]"));
    }

    @Test
    void testMultiModuleProjectProgressIsRelativeToTheBuiltReactor() {
        // the counters must be relative to the reactor under build, even when the reactor is only
        // a subset of all the projects collected for the project (e.g. a -pl / subdirectory build)
        MavenProject project1 = generateMavenProject("Apache Maven Embedder 1");
        MavenProject project2 = generateMavenProject("Apache Maven Embedder 2");
        MavenProject project3 = generateMavenProject("Apache Maven Embedder 3");
        MavenProject project4 = generateMavenProject("Apache Maven Embedder 4");
        // projects collected but not part of the built reactor
        MavenProject project5 = generateMavenProject("Apache Maven Embedder 5");
        MavenProject project6 = generateMavenProject("Apache Maven Embedder 6");

        MavenSession session = mock(MavenSession.class);
        when(session.getProjects()).thenReturn(List.of(project1, project2, project3, project4));
        lenient()
                .when(session.getAllProjects())
                .thenReturn(List.of(project5, project6, project1, project2, project3, project4));

        ExecutionEvent sessionStartedEvent = mock(ExecutionEvent.class);
        when(sessionStartedEvent.getSession()).thenReturn(session);
        ExecutionEvent projectStartedEvent1 = mock(ExecutionEvent.class);
        when(projectStartedEvent1.getProject()).thenReturn(project1);
        ExecutionEvent projectStartedEvent2 = mock(ExecutionEvent.class);
        when(projectStartedEvent2.getProject()).thenReturn(project2);
        ExecutionEvent projectStartedEvent3 = mock(ExecutionEvent.class);
        when(projectStartedEvent3.getProject()).thenReturn(project3);
        ExecutionEvent projectStartedEvent4 = mock(ExecutionEvent.class);
        when(projectStartedEvent4.getProject()).thenReturn(project4);

        executionEventLogger.sessionStarted(sessionStartedEvent);
        executionEventLogger.projectStarted(projectStartedEvent1);
        executionEventLogger.projectStarted(projectStartedEvent2);
        executionEventLogger.projectStarted(projectStartedEvent3);
        executionEventLogger.projectStarted(projectStartedEvent4);

        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 1.*\\[1\\/4\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 2.*\\[2\\/4\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 3.*\\[3\\/4\\]"));
        inOrder.verify(logger).info(matches(".*Apache Maven Embedder 4.*\\[4\\/4\\]"));
    }

    @Test
    void testSessionEndedSingleProject() {
        // prepare
        MavenExecutionResult executionResult = new DefaultMavenExecutionResult();

        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);

        // execute
        executionEventLogger.sessionEnded(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        verifyBuildResultLine(inOrder, false);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
    }

    @Test
    void testSessionEndedSuccessMultimodule() {
        // prepare
        MavenProject project1 = generateMavenProject("Maven Project artifact1");
        MavenProject project2 = generateMavenProject("Maven Project artifact2");
        MavenProject project3 = generateMavenProject("Maven Project artifact3");

        MavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildSuccess(project1, 1000));
        executionResult.addBuildSummary(new BuildSuccess(project2, 2000));
        executionResult.addBuildSummary(new BuildSuccess(project3, 3000));

        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();

        ProjectDependencyGraph projectDependencyGraph = mock(ProjectDependencyGraph.class);
        when(projectDependencyGraph.getSortedProjects()).thenReturn(Arrays.asList(project1, project2, project3));

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);
        when(mavenSession.getProjects()).thenReturn(Arrays.asList(project1, project2, project3));
        when(mavenSession.getTopLevelProject()).thenReturn(project1);
        when(mavenSession.getProjectDependencyGraph()).thenReturn(projectDependencyGraph);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);

        // execute
        executionEventLogger.sessionEnded(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        inOrder.verify(logger).info("Reactor Summary for Maven Project artifact1 3.5.4-SNAPSHOT:");
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("Maven Project artifact1 ............................ SUCCESS [  1.000 s]");
        inOrder.verify(logger).info("Maven Project artifact2 ............................ SUCCESS [  2.000 s]");
        inOrder.verify(logger).info("Maven Project artifact3 ............................ SUCCESS [  3.000 s]");
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        verifyBuildResultLine(inOrder, false);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
    }

    @Test
    void testSessionEndedSuccessWithSkippedModules() {
        // prepare
        MavenProject project1 = generateMavenProject("Maven Project artifact1");
        MavenProject project2 = generateMavenProject("Maven Project artifact2");
        MavenProject project3 = generateMavenProject("Maven Project artifact3");

        MavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildSuccess(project1, 1000));
        executionResult.addBuildSummary(new BuildSuccess(project3, 3000));

        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();

        ProjectDependencyGraph projectDependencyGraph = mock(ProjectDependencyGraph.class);
        when(projectDependencyGraph.getSortedProjects()).thenReturn(Arrays.asList(project1, project2, project3));

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);
        when(mavenSession.getProjects()).thenReturn(Arrays.asList(project1, project2, project3));
        when(mavenSession.getTopLevelProject()).thenReturn(project1);
        when(mavenSession.getProjectDependencyGraph()).thenReturn(projectDependencyGraph);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);

        // execute
        executionEventLogger.sessionEnded(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        inOrder.verify(logger).info("Reactor Summary for Maven Project artifact1 3.5.4-SNAPSHOT:");
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("Maven Project artifact2 ............................ SKIPPED");
        inOrder.verify(logger).info("Maven Project artifact1 ............................ SUCCESS [  1.000 s]");
        inOrder.verify(logger).info("Maven Project artifact3 ............................ SUCCESS [  3.000 s]");
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        verifyBuildResultLine(inOrder, false);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
    }

    @Test
    void testSessionEndedFailureMixedWithSkippedModules() {
        // prepare
        MavenProject project1 = generateMavenProject("Maven Project artifact1");
        MavenProject project2 = generateMavenProject("Maven Project artifact2");
        MavenProject project3 = generateMavenProject("Maven Project artifact3");

        MavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildSuccess(project1, 1000));
        executionResult.addBuildSummary(new BuildSuccess(project3, 3000));
        executionResult.addException(new Exception("Failure"));

        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();

        ProjectDependencyGraph projectDependencyGraph = mock(ProjectDependencyGraph.class);
        when(projectDependencyGraph.getSortedProjects()).thenReturn(Arrays.asList(project1, project2, project3));

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);
        when(mavenSession.getProjects()).thenReturn(Arrays.asList(project1, project2, project3));
        when(mavenSession.getTopLevelProject()).thenReturn(project1);
        when(mavenSession.getProjectDependencyGraph()).thenReturn(projectDependencyGraph);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);

        // execute
        executionEventLogger.sessionEnded(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        inOrder.verify(logger).info("Reactor Summary for Maven Project artifact1 3.5.4-SNAPSHOT:");
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("Maven Project artifact2 ............................ SKIPPED");
        inOrder.verify(logger).info("Maven Project artifact1 ............................ SUCCESS [  1.000 s]");
        inOrder.verify(logger).info("Maven Project artifact3 ............................ SUCCESS [  3.000 s]");
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        verifyBuildResultLine(inOrder, true);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
    }

    @Test
    void testSessionEndedFailureMultimodule() {
        // prepare
        MavenProject project1 = generateMavenProject("Maven Project artifact1");

        MavenProject project2 = generateMavenProject("Maven Project artifact2");
        MavenProject project3 = generateMavenProject("Maven Project artifact3");

        MavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildSuccess(project1, 1000));
        executionResult.addBuildSummary(new BuildFailure(project2, 2000, new Exception("Failure")));
        executionResult.addException(new Exception("Failure"));

        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();

        ProjectDependencyGraph projectDependencyGraph = mock(ProjectDependencyGraph.class);
        when(projectDependencyGraph.getSortedProjects()).thenReturn(Arrays.asList(project1, project2, project3));

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);
        when(mavenSession.getProjects()).thenReturn(Arrays.asList(project1, project2, project3));
        when(mavenSession.getTopLevelProject()).thenReturn(project1);
        when(mavenSession.getProjectDependencyGraph()).thenReturn(projectDependencyGraph);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);

        // execute
        executionEventLogger.sessionEnded(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        inOrder.verify(logger).info("Reactor Summary for Maven Project artifact1 3.5.4-SNAPSHOT:");
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("Maven Project artifact3 ............................ SKIPPED");
        inOrder.verify(logger).info("Maven Project artifact1 ............................ SUCCESS [  1.000 s]");
        inOrder.verify(logger).error("Maven Project artifact2 ............................ FAILURE [  2.000 s]");
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        verifyBuildResultLine(inOrder, true);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
    }

    @Test
    void testSessionEndedFailureMultimoduleWithSeparatedFailures() {
        // prepare
        MavenProject project1 = generateMavenProject("Maven Project artifact1");
        MavenProject project2 = generateMavenProject("Maven Project artifact2");
        MavenProject project3 = generateMavenProject("Maven Project artifact3");
        MavenProject project4 = generateMavenProject("Maven Project artifact4");
        MavenProject project5 = generateMavenProject("Maven Project artifact5");
        MavenProject project6 = generateMavenProject("Maven Project artifact6");

        MavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildSuccess(project1, 1000));
        executionResult.addBuildSummary(new BuildFailure(project2, 2000, new Exception("Failure 1")));
        executionResult.addBuildSummary(new BuildSuccess(project3, 3000));
        executionResult.addBuildSummary(new BuildSuccess(project4, 4000));
        executionResult.addBuildSummary(new BuildFailure(project5, 5000, new Exception("Failure 2")));
        executionResult.addException(new Exception("Failure 1"));
        executionResult.addException(new Exception("Failure 2"));

        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();

        ProjectDependencyGraph projectDependencyGraph = mock(ProjectDependencyGraph.class);
        when(projectDependencyGraph.getSortedProjects())
                .thenReturn(Arrays.asList(project1, project2, project3, project4, project5, project6));

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);
        when(mavenSession.getProjects())
                .thenReturn(Arrays.asList(project1, project2, project3, project4, project5, project6));
        when(mavenSession.getTopLevelProject()).thenReturn(project1);
        when(mavenSession.getProjectDependencyGraph()).thenReturn(projectDependencyGraph);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);

        // execute
        executionEventLogger.sessionEnded(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        inOrder.verify(logger).info("Reactor Summary for Maven Project artifact1 3.5.4-SNAPSHOT:");
        inOrder.verify(logger).info("");
        inOrder.verify(logger).info("Maven Project artifact6 ............................ SKIPPED");
        inOrder.verify(logger).info("Maven Project artifact1 ............................ SUCCESS [  1.000 s]");
        inOrder.verify(logger).info("Maven Project artifact3 ............................ SUCCESS [  3.000 s]");
        inOrder.verify(logger).info("Maven Project artifact4 ............................ SUCCESS [  4.000 s]");
        inOrder.verify(logger).error("Maven Project artifact2 ............................ FAILURE [  2.000 s]");
        inOrder.verify(logger).error("Maven Project artifact5 ............................ FAILURE [  5.000 s]");
        inOrder.verify(logger).info("------------------------------------------------------------------------");
        verifyBuildResultLine(inOrder, true);
        inOrder.verify(logger).info("------------------------------------------------------------------------");
    }

    @Test
    void testProjectSkippedBecauseADependencyFailed() {
        // prepare
        MavenProject failed = generateMavenProject("Maven Project artifact1");
        MavenProject skipped = generateMavenProject("Maven Project artifact2");

        DefaultMavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildFailure(failed, 1000, new Exception("Failure")));

        ExecutionEvent event = skipEvent(skipped, executionResult, Arrays.asList(failed));

        // execute
        executionEventLogger.projectSkipped(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("Skipping Maven Project artifact2");
        inOrder.verify(logger)
                .info("{} was not built because a module it depends on failed to build.", "Maven Project artifact2");
    }

    @Test
    void testFinalResultLineLayout() {
        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();
        executionRequest.setDegreeOfConcurrency(4);
        ExecutionEvent event = sessionEndedEvent(new DefaultMavenExecutionResult(), executionRequest);

        ExecutionEventLogger loggerWithWidth = new ExecutionEventLogger(messageBuilderFactory, logger, 130);
        loggerWithWidth.sessionEnded(event);

        String result = captureSuccessResultLine();
        int totalIndex = result.indexOf("Total time:  ");
        int finishedIndex = result.indexOf("Finished at: ");
        int finishedLength = result.length() - finishedIndex;
        int lineLength = 130 - 8;
        assertTrue(totalIndex >= 0);
        assertTrue(result.contains(" (Wall Clock)"));
        assertEquals((lineLength - finishedLength) / 2, totalIndex);
        assertEquals(lineLength - finishedLength, finishedIndex);
    }

    @Test
    void testFinalResultLineAtMinimumTerminalWidth() {
        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();
        executionRequest.setStartInstant(
                MonotonicClock.now().minus(Duration.ofMinutes(1).plusSeconds(18)));
        ExecutionEvent event = sessionEndedEvent(new DefaultMavenExecutionResult(), executionRequest);

        ExecutionEventLogger loggerWithWidth = new ExecutionEventLogger(messageBuilderFactory, logger, 30);
        loggerWithWidth.sessionEnded(event);

        String result = captureSuccessResultLine();
        assertResultLineFieldSpacing(result, "BUILD SUCCESS");
    }

    @Test
    void testFinalResultLineAtDefaultTerminalWidth() {
        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();
        executionRequest.setStartInstant(
                MonotonicClock.now().minus(Duration.ofMinutes(1).plusSeconds(18)));
        ExecutionEvent event = sessionEndedEvent(new DefaultMavenExecutionResult(), executionRequest);

        ExecutionEventLogger loggerWithWidth = new ExecutionEventLogger(messageBuilderFactory, logger, 80);
        loggerWithWidth.sessionEnded(event);

        String result = captureSuccessResultLine();
        assertResultLineFieldSpacing(result, "BUILD SUCCESS");
    }

    @Test
    void testFinalResultLineAtDefaultTerminalWidthWithParallelBuild() {
        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();
        executionRequest.setDegreeOfConcurrency(4);
        executionRequest.setStartInstant(
                MonotonicClock.now().minus(Duration.ofMinutes(1).plusSeconds(18)));
        ExecutionEvent event = sessionEndedEvent(new DefaultMavenExecutionResult(), executionRequest);

        ExecutionEventLogger loggerWithWidth = new ExecutionEventLogger(messageBuilderFactory, logger, 80);
        loggerWithWidth.sessionEnded(event);

        String result = captureSuccessResultLine();
        assertResultLineFieldSpacing(result, "BUILD SUCCESS");
        assertTrue(result.contains(" (Wall Clock)"));
    }

    @Test
    void testFinalResultLineFailureAtDefaultTerminalWidth() {
        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();
        executionRequest.setStartInstant(
                MonotonicClock.now().minus(Duration.ofMinutes(1).plusSeconds(18)));
        DefaultMavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addException(new Exception("Failure"));
        ExecutionEvent event = sessionEndedEvent(executionResult, executionRequest);

        ExecutionEventLogger loggerWithWidth = new ExecutionEventLogger(messageBuilderFactory, logger, 80);
        loggerWithWidth.sessionEnded(event);

        String result = captureErrorResultLine();
        assertResultLineFieldSpacing(result, "BUILD FAILURE");
    }

    @Test
    void testFinalResultLineBorrowsFromStatusPaddingToKeepMinimumSpacing() {
        MavenExecutionRequest executionRequest = new DefaultMavenExecutionRequest();
        executionRequest.setDegreeOfConcurrency(4);
        executionRequest.setStartInstant(
                MonotonicClock.now().minus(Duration.ofMinutes(1).plusSeconds(18)));
        ExecutionEvent event = sessionEndedEvent(new DefaultMavenExecutionResult(), executionRequest);

        int terminalWidth = 112;
        int lineLength = terminalWidth - 8;
        ExecutionEventLogger loggerWithWidth = new ExecutionEventLogger(messageBuilderFactory, logger, terminalWidth);
        loggerWithWidth.sessionEnded(event);

        String result = captureSuccessResultLine();
        assertResultLineFieldSpacing(result, "BUILD SUCCESS");
        int finishedIndex = result.indexOf("Finished at: ");
        int finishedLength = result.length() - finishedIndex;
        assertEquals(lineLength - finishedLength, finishedIndex);
        assertEquals(lineLength, result.length());
    }

    private static void assertResultLineFieldSpacing(String result, String status) {
        int totalIndex = result.indexOf("Total time:  ");
        int finishedIndex = result.indexOf("Finished at: ");
        assertTrue(result.startsWith(status), "Expected line to start with " + status + ": " + result);
        assertTrue(totalIndex >= status.length() + 2, "Expected at least 2 spaces after " + status + ": " + result);
        assertTrue(finishedIndex > totalIndex, "Expected Finished at after Total time: " + result);
        assertTrue(
                result.substring(totalIndex, finishedIndex).endsWith("  "),
                "Expected at least 2 spaces before Finished at: " + result);
    }

    private String captureErrorResultLine() {
        ArgumentCaptor<String> lines = ArgumentCaptor.forClass(String.class);
        verify(logger).error(lines.capture());
        return lines.getValue();
    }

    private static ExecutionEvent sessionEndedEvent(
            MavenExecutionResult executionResult, MavenExecutionRequest executionRequest) {
        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getRequest()).thenReturn(executionRequest);
        when(mavenSession.getProjects()).thenReturn(Collections.emptyList());

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getSession()).thenReturn(mavenSession);
        return event;
    }

    private String captureSuccessResultLine() {
        ArgumentCaptor<String> lines = ArgumentCaptor.forClass(String.class);
        verify(logger, times(3)).info(lines.capture());
        return lines.getAllValues().stream()
                .filter(line -> line.startsWith("BUILD SUCCESS"))
                .findFirst()
                .orElseThrow();
    }

    private void verifyBuildResultLine(InOrder inOrder, boolean failure) {
        String status = failure ? "BUILD FAILURE" : "BUILD SUCCESS";
        if (failure) {
            inOrder.verify(logger)
                    .error(argThat((String line) -> line.startsWith(status)
                            && line.contains("Total time:  ")
                            && line.contains("Finished at: ")));
        } else {
            inOrder.verify(logger)
                    .info(argThat((String line) -> line.startsWith(status)
                            && line.contains("Total time:  ")
                            && line.contains("Finished at: ")));
        }
    }

    @Test
    void testProjectSkippedBecauseTheBuildWasStopped() {
        // prepare
        MavenProject unrelated = generateMavenProject("Maven Project artifact1");
        MavenProject skipped = generateMavenProject("Maven Project artifact2");

        DefaultMavenExecutionResult executionResult = new DefaultMavenExecutionResult();
        executionResult.addBuildSummary(new BuildFailure(unrelated, 1000, new Exception("Failure")));

        // the skipped project has no upstream projects at all, so the failure cannot be blamed on one
        ExecutionEvent event = skipEvent(skipped, executionResult, Collections.emptyList());

        // execute
        executionEventLogger.projectSkipped(event);

        // verify
        InOrder inOrder = inOrder(logger);
        inOrder.verify(logger).info("Skipping Maven Project artifact2");
        inOrder.verify(logger)
                .info(
                        "{} was not built because the build was stopped after an earlier failure.",
                        "Maven Project artifact2");
    }

    private ExecutionEvent skipEvent(
            MavenProject skipped, MavenExecutionResult executionResult, List<MavenProject> upstream) {
        ProjectDependencyGraph projectDependencyGraph = mock(ProjectDependencyGraph.class);
        when(projectDependencyGraph.getUpstreamProjects(skipped, true)).thenReturn(upstream);

        MavenSession mavenSession = mock(MavenSession.class);
        when(mavenSession.getResult()).thenReturn(executionResult);
        when(mavenSession.getProjectDependencyGraph()).thenReturn(projectDependencyGraph);

        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.getProject()).thenReturn(skipped);
        when(event.getSession()).thenReturn(mavenSession);
        return event;
    }

    private static MavenProject generateMavenProject(String projectName) {
        MavenProject project = mock(MavenProject.class);
        lenient().when(project.getPackaging()).thenReturn("jar");
        lenient().when(project.getVersion()).thenReturn("3.5.4-SNAPSHOT");
        lenient().when(project.getName()).thenReturn(projectName);
        return project;
    }

    private static String adaptDirSeparator(String path) {
        return path.replace('/', File.separatorChar).replace('\\', File.separatorChar);
    }
}
