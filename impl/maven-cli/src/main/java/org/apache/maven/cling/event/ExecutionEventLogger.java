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
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.maven.api.MonotonicClock;
import org.apache.maven.api.logging.LoggerManager;
import org.apache.maven.api.services.MessageBuilder;
import org.apache.maven.api.services.MessageBuilderFactory;
import org.apache.maven.execution.AbstractExecutionListener;
import org.apache.maven.execution.BuildFailure;
import org.apache.maven.execution.BuildSuccess;
import org.apache.maven.execution.BuildSummary;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.MavenExecutionResult;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.project.MavenProject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.apache.maven.cling.utils.CLIReportingUtils.formatDuration;
import static org.apache.maven.cling.utils.CLIReportingUtils.formatTimestamp;

/**
 * Logs execution events to logger, eventually user-supplied.
 *
 */
public class ExecutionEventLogger extends AbstractExecutionListener {
    private static final int MAX_LOG_PREFIX_SIZE = 8; // "[ERROR] "
    private static final int PROJECT_STATUS_SUFFIX_SIZE = 20; // "SUCCESS [  0.000 s]"
    private static final int MIN_TERMINAL_WIDTH = 60;
    private static final int DEFAULT_TERMINAL_WIDTH = 80;
    private static final int MAX_TERMINAL_WIDTH = 130;
    private static final int MAX_PADDED_BUILD_TIME_DURATION_LENGTH = 9;
    private static final int MIN_RESULT_FIELD_SPACING = 2;

    private final MessageBuilderFactory messageBuilderFactory;
    private final Logger logger;
    private final org.apache.maven.api.logging.LogLevel failOnSeverity;
    private int terminalWidth;
    private int lineLength;
    private int maxProjectNameLength;
    private int totalProjects;
    private volatile int currentVisitedProjectCount;
    // a project built again, for instance by an aggregator goal on the command line, keeps its number
    private final Map<MavenProject, Integer> projectNumbers = new HashMap<>();

    public ExecutionEventLogger(MessageBuilderFactory messageBuilderFactory) {
        this(messageBuilderFactory, LoggerFactory.getLogger(ExecutionEventLogger.class), -1, null);
    }

    public ExecutionEventLogger(MessageBuilderFactory messageBuilderFactory, Logger logger) {
        this(messageBuilderFactory, logger, -1, null);
    }

    public ExecutionEventLogger(MessageBuilderFactory messageBuilderFactory, Logger logger, int terminalWidth) {
        this(messageBuilderFactory, logger, terminalWidth, null);
    }

    public ExecutionEventLogger(
            MessageBuilderFactory messageBuilderFactory,
            Logger logger,
            int terminalWidth,
            org.apache.maven.api.logging.LogLevel failOnSeverity) {
        this.logger = Objects.requireNonNull(logger, "logger cannot be null");
        this.messageBuilderFactory = messageBuilderFactory;
        this.terminalWidth = terminalWidth;
        this.failOnSeverity = failOnSeverity;
    }

    private static String chars(char c, int count) {
        return String.valueOf(c).repeat(Math.max(0, count));
    }

    private void infoLine(char c) {
        infoMain(chars(c, lineLength));
    }

    private void infoMain(String msg) {
        logger.info(builder().strong(msg).toString());
    }

    private void init() {
        if (maxProjectNameLength == 0) {
            if (terminalWidth < 0) {
                terminalWidth = messageBuilderFactory.getTerminalWidth();
            }
            terminalWidth = Math.min(
                    MAX_TERMINAL_WIDTH,
                    Math.max(terminalWidth <= 0 ? DEFAULT_TERMINAL_WIDTH : terminalWidth, MIN_TERMINAL_WIDTH));
            lineLength = terminalWidth - MAX_LOG_PREFIX_SIZE;
            maxProjectNameLength = lineLength - PROJECT_STATUS_SUFFIX_SIZE;
        }
    }

    @Override
    public void projectDiscoveryStarted(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            logger.info("Scanning for projects...");
        }
    }

    @Override
    public void sessionStarted(ExecutionEvent event) {
        if (logger.isInfoEnabled() && event.getSession().getProjects().size() > 1) {
            init();
            infoLine('-');

            infoMain("Reactor Build Order:");

            logger.info("");

            final List<MavenProject> projects = event.getSession().getProjects();
            for (MavenProject project : projects) {
                int len = lineLength
                        - project.getName().length()
                        - project.getPackaging().length()
                        - 2;
                logger.info("{}{}[{}]", project.getName(), chars(' ', (len > 0) ? len : 1), project.getPackaging());
            }

            currentVisitedProjectCount = 0;
            totalProjects = projects.size();
        }
    }

    @Override
    public void sessionEnded(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            if (event.getSession().getProjects().size() > 1) {
                logReactorSummary(event.getSession());
            }

            if (failOnSeverity != null && LoggerManager.get().hasReached(failOnSeverity)) {
                event.getSession()
                        .getResult()
                        .addException(
                                new Exception("Build failed due to log statements with a higher severity than allowed. "
                                        + "Fix the logged issues or remove flag --fail-on-severity (-fos)."));
            }

            infoLine('-');
            logResult(event.getSession());
            infoLine('-');
        }
    }

    private boolean isSingleVersionedReactor(MavenSession session) {
        boolean result = true;

        MavenProject topProject = session.getTopLevelProject();
        List<MavenProject> sortedProjects = session.getProjectDependencyGraph().getSortedProjects();
        for (MavenProject mavenProject : sortedProjects) {
            if (!topProject.getVersion().equals(mavenProject.getVersion())) {
                result = false;
                break;
            }
        }

        return result;
    }

    private void logReactorSummary(MavenSession session) {
        boolean isSingleVersion = isSingleVersionedReactor(session);

        infoLine('-');

        StringBuilder summary = new StringBuilder("Reactor Summary");
        if (isSingleVersion) {
            summary.append(" for ");
            summary.append(session.getTopLevelProject().getName());
            summary.append(" ");
            summary.append(session.getTopLevelProject().getVersion());
        }
        summary.append(":");
        infoMain(summary.toString());

        logger.info("");

        MavenExecutionResult result = session.getResult();

        List<MavenProject> projects = session.getProjects();

        String skippedMessage = builder().warning("SKIPPED").build();
        String successMessage = builder().success("SUCCESS").build();
        String failureMessage = builder().failure("FAILURE").build();
        String unknownMessage = builder().warning("UNKNOWN").build();

        List<ReactorSummaryEntry> entries = new ArrayList<>(projects.size());
        for (MavenProject project : projects) {
            BuildSummary buildSummary = result.getBuildSummary(project);

            String statusMessage;
            int group;
            if (buildSummary instanceof BuildSuccess) {
                statusMessage = successMessage;
                group = 1;
            } else if (buildSummary instanceof BuildFailure) {
                statusMessage = failureMessage;
                group = 2;
            } else if (buildSummary == null) {
                statusMessage = skippedMessage;
                group = 0;
            } else {
                statusMessage = unknownMessage;
                group = 2;
            }
            entries.add(new ReactorSummaryEntry(project, buildSummary, group, statusMessage));
        }

        ReactorSummaryRequest request = new ReactorSummaryRequest(entries, isSingleVersion);

        logReactorSummaryGroup(request, 0);
        logReactorSummaryGroup(request, 1);
        logReactorSummaryGroup(request, 2);
    }

    private void logReactorSummaryGroup(ReactorSummaryRequest request, int group) {
        StringBuilder buffer = new StringBuilder(128);

        for (ReactorSummaryEntry entry : request.entries()) {
            if (entry.group() != group) {
                continue;
            }

            buffer.append(entry.project().getName());
            buffer.append(' ');

            if (!request.isSingleVersion()) {
                buffer.append(entry.project().getVersion());
                buffer.append(' ');
            }

            if (buffer.length() <= maxProjectNameLength) {
                while (buffer.length() < maxProjectNameLength) {
                    buffer.append('.');
                }
                buffer.append(' ');
            }

            buffer.append(entry.statusMessage());
            if (entry.buildSummary() != null) {
                formatBuildTime(buffer, entry.buildSummary());
            }

            if (entry.buildSummary() instanceof BuildFailure) {
                logger.error(buffer.toString());
            } else {
                logger.info(buffer.toString());
            }
            buffer.setLength(0);
        }
    }

    private record ReactorSummaryRequest(List<ReactorSummaryEntry> entries, boolean isSingleVersion) {}

    private record ReactorSummaryEntry(
            MavenProject project, BuildSummary buildSummary, int group, String statusMessage) {}

    private void formatBuildTime(StringBuilder buffer, BuildSummary buildSummary) {
        buffer.append(" [");
        String buildTimeDuration = formatDuration(buildSummary.getExecTime());
        int padSize = MAX_PADDED_BUILD_TIME_DURATION_LENGTH - buildTimeDuration.length();
        if (padSize > 0) {
            buffer.append(chars(' ', padSize));
        }
        buffer.append(buildTimeDuration);
        buffer.append(']');
    }

    private void logResult(MavenSession session) {
        boolean failure = session.getResult().hasExceptions();
        String status = failure ? "BUILD FAILURE" : "BUILD SUCCESS";

        Instant finish = MonotonicClock.now();
        Duration time = Duration.between(session.getRequest().getStartInstant(), finish);
        String wallClock = session.getRequest().getDegreeOfConcurrency() > 1 ? " (Wall Clock)" : "";
        String totalTime = "Total time:  " + formatDuration(time) + wallClock;

        ZonedDateTime rounded = finish.truncatedTo(ChronoUnit.SECONDS).atZone(ZoneId.systemDefault());
        String finishedAt = "Finished at: " + formatTimestamp(rounded);

        int leftWidth = Math.max(0, (lineLength - finishedAt.length()) / 2);
        int middleWidth = Math.max(0, lineLength - leftWidth - finishedAt.length());

        int statusPadding = Math.max(MIN_RESULT_FIELD_SPACING, leftWidth - status.length());
        int totalTimePadding = Math.max(MIN_RESULT_FIELD_SPACING, middleWidth - totalTime.length());
        int overflow = Math.max(0, totalTime.length() + MIN_RESULT_FIELD_SPACING - middleWidth);
        statusPadding = Math.max(MIN_RESULT_FIELD_SPACING, statusPadding - overflow);

        MessageBuilder buffer = builder();
        if (failure) {
            buffer.failure(status);
        } else {
            buffer.success(status);
        }
        buffer.a(chars(' ', statusPadding));
        buffer.a(totalTime);
        buffer.a(chars(' ', totalTimePadding));
        buffer.a(finishedAt);

        if (failure) {
            logger.error(buffer.toString());
        } else {
            logger.info(buffer.toString());
        }
    }

    private MessageBuilder builder() {
        return messageBuilderFactory.builder();
    }

    @Override
    public void projectSkipped(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            logger.info("");
            infoLine('-');
            String name = event.getProject().getName();
            infoMain("Skipping " + name);
            if (dependsOnFailedProject(event)) {
                logger.info("{} was not built because a module it depends on failed to build.", name);
            } else {
                logger.info("{} was not built because the build was stopped after an earlier failure.", name);
            }

            infoLine('-');
        }
    }

    /**
     * A project can be skipped for two different reasons: one of the modules it depends on failed,
     * or the reactor was stopped after an unrelated module failed. Only the first one lets us blame
     * a dependency, so tell them apart instead of always reporting the same cause.
     * When the answer cannot be established, the dependency wording is kept.
     */
    private boolean dependsOnFailedProject(ExecutionEvent event) {
        MavenSession session = event.getSession();
        MavenProject project = event.getProject();
        if (session == null || project == null || session.getProjectDependencyGraph() == null) {
            return true;
        }
        MavenExecutionResult result = session.getResult();
        return result == null
                || session.getProjectDependencyGraph().getUpstreamProjects(project, true).stream()
                        .anyMatch(upstream -> result.getBuildSummary(upstream) instanceof BuildFailure);
    }

    @Override
    public void projectStarted(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            MavenProject project = event.getProject();

            logger.info("");

            // -------< groupId:artifactId >-------
            String projectKey = project.getGroupId() + ':' + project.getArtifactId();

            final String preHeader = "--< ";
            final String postHeader = " >--";

            final int headerLen = preHeader.length() + projectKey.length() + postHeader.length();

            String prefix = chars('-', Math.max(0, (lineLength - headerLen) / 2)) + preHeader;

            String suffix =
                    postHeader + chars('-', Math.max(0, lineLength - headerLen - prefix.length() + preHeader.length()));

            logger.info(
                    builder().strong(prefix).project(projectKey).strong(suffix).toString());

            // Building Project Name Version    [i/n]
            String building = "Building " + event.getProject().getName() + " "
                    + event.getProject().getVersion();

            if (totalProjects <= 1) {
                infoMain(building);
            } else {
                // display progress [i/n]
                int number;
                synchronized (this) {
                    Integer known = projectNumbers.get(event.getProject());
                    if (known == null) {
                        known = ++currentVisitedProjectCount;
                        projectNumbers.put(event.getProject(), known);
                    }
                    number = known;
                }
                String progress = " [" + number + '/' + totalProjects + ']';

                int pad = lineLength - building.length() - progress.length();

                infoMain(building + ((pad > 0) ? chars(' ', pad) : "") + progress);
            }

            // path to pom.xml
            File currentPom = project.getFile();
            if (currentPom != null) {
                MavenSession session = event.getSession();
                Path current = currentPom.toPath().toAbsolutePath().normalize();
                Path topDirectory = session.getTopDirectory();
                if (topDirectory != null && current.startsWith(topDirectory)) {
                    current = topDirectory.relativize(current);
                }
                logger.info("  from " + current);
            }

            // ----------[ packaging ]----------
            prefix = chars('-', Math.max(0, (lineLength - project.getPackaging().length() - 4) / 2));
            suffix = chars('-', Math.max(0, lineLength - project.getPackaging().length() - 4 - prefix.length()));
            infoMain(prefix + "[ " + project.getPackaging() + " ]" + suffix);
        }
    }

    @Override
    public void mojoSkipped(ExecutionEvent event) {
        if (logger.isWarnEnabled()) {
            init();
            logger.warn(
                    "Goal '{}' requires online mode for execution but Maven is currently offline, skipping",
                    event.getMojoExecution().getGoal());
        }
    }

    /**
     * <pre>--- mojo-artifactId:version:goal (mojo-executionId) @ project-artifactId ---</pre>
     */
    @Override
    public void mojoStarted(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            logger.info("");

            MessageBuilder buffer = builder().strong("--- ");
            append(buffer, event.getMojoExecution());
            append(buffer, event.getProject());
            buffer.strong(" ---");

            logger.info(buffer.toString());
        }
    }

    // CHECKSTYLE_OFF: LineLength
    /**
     * <pre>&gt;&gt;&gt; mojo-artifactId:version:goal (mojo-executionId) &gt; :forked-goal @ project-artifactId &gt;&gt;&gt;</pre>
     * <pre>&gt;&gt;&gt; mojo-artifactId:version:goal (mojo-executionId) &gt; [lifecycle]phase @ project-artifactId &gt;&gt;&gt;</pre>
     */
    // CHECKSTYLE_ON: LineLength
    @Override
    public void forkStarted(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            logger.info("");

            MessageBuilder buffer = builder().strong(">>> ");
            append(buffer, event.getMojoExecution());
            buffer.strong(" > ");
            appendForkInfo(buffer, event.getMojoExecution().getMojoDescriptor());
            append(buffer, event.getProject());
            buffer.strong(" >>>");

            logger.info(buffer.toString());
        }
    }

    // CHECKSTYLE_OFF: LineLength
    /**
     * <pre>&lt;&lt;&lt; mojo-artifactId:version:goal (mojo-executionId) &lt; :forked-goal @ project-artifactId &lt;&lt;&lt;</pre>
     * <pre>&lt;&lt;&lt; mojo-artifactId:version:goal (mojo-executionId) &lt; [lifecycle]phase @ project-artifactId &lt;&lt;&lt;</pre>
     */
    // CHECKSTYLE_ON: LineLength
    @Override
    public void forkSucceeded(ExecutionEvent event) {
        if (logger.isInfoEnabled()) {
            init();
            logger.info("");

            MessageBuilder buffer = builder().strong("<<< ");
            append(buffer, event.getMojoExecution());
            buffer.strong(" < ");
            appendForkInfo(buffer, event.getMojoExecution().getMojoDescriptor());
            append(buffer, event.getProject());
            buffer.strong(" <<<");

            logger.info(buffer.toString());

            logger.info("");
        }
    }

    private void append(MessageBuilder buffer, MojoExecution me) {
        String prefix = me.getMojoDescriptor().getPluginDescriptor().getGoalPrefix();
        if (prefix == null || prefix.isEmpty()) {
            prefix = me.getGroupId() + ":" + me.getArtifactId();
        }
        buffer.mojo(prefix + ':' + me.getVersion() + ':' + me.getGoal());
        if (me.getExecutionId() != null) {
            buffer.a(' ').strong('(' + me.getExecutionId() + ')');
        }
    }

    private void appendForkInfo(MessageBuilder buffer, MojoDescriptor md) {
        StringBuilder buff = new StringBuilder();
        if (md.getExecutePhase() != null && !md.getExecutePhase().isEmpty()) {
            // forked phase
            if (md.getExecuteLifecycle() != null && !md.getExecuteLifecycle().isEmpty()) {
                buff.append('[');
                buff.append(md.getExecuteLifecycle());
                buff.append(']');
            }
            buff.append(md.getExecutePhase());
        } else {
            // forked goal
            buff.append(':');
            buff.append(md.getExecuteGoal());
        }
        buffer.strong(buff.toString());
    }

    private void append(MessageBuilder buffer, MavenProject project) {
        buffer.a(" @ ").project(project.getArtifactId());
    }

    @Override
    public void forkedProjectStarted(ExecutionEvent event) {
        if (logger.isInfoEnabled()
                && event.getMojoExecution().getForkedExecutions().size() > 1) {
            init();
            logger.info("");
            infoLine('>');

            infoMain("Forking " + event.getProject().getName() + " "
                    + event.getProject().getVersion());

            infoLine('>');
        }
    }
}
