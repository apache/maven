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
package org.apache.maven.it;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.apache.maven.it.MavenITgh13762AfterAllVsAggregatorTest.Observation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that the builders recognize an aggregation goal by the same trigger. A goal is meant to aggregate over the
 * children of its project if it declares {@code aggregator = true} or, as a Maven 4 goal, an
 * {@code @After(type = CHILDREN)} constraint ({@code MojoAggregation.aggregatesChildren()}).
 * <p>
 * Each test builds the same reactor twice, with the probe bound to {@code after:all} at the root: once as a legacy
 * aggregator, once as a Maven 4 goal declaring {@code @After(phase = "package", type = CHILDREN)}. Both executions
 * disable inheritance, so the trigger is the only difference. The legacy behavior is the expected value.
 * <p>
 * Every build must also get as far as packaging module {@code a}, which no test lets fail. This keeps a build that
 * fails before any project runs from matching the legacy aggregator by accident, for example when it is suppressed
 * after a child failure.
 * <p>
 * The tests for a direct invocation on the command line compare the two goals without any lifecycle phase. There,
 * the task segment calculation decides whether a goal runs once on the root project or in every module; the legacy
 * builders and the concurrent builder each have their own.
 * <p>
 * The probe records in {@code target/probe.txt} which of the children {@code a} and {@code b} had completed their
 * {@code package} phase when it ran, see {@link MavenITgh13762AfterAllVsAggregatorTest}.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class MavenITgh13762AggregationTriggerTest extends AbstractMavenIntegrationTestCase {

    private static final String RESOURCES = "gh-13762-after-all-vs-aggregator";

    /** Legacy form: {@code aggregator = true}, bound to {@code after:all} at the root. */
    private static final String FLAG = "aggregator-flag-after-all";

    /** Maven 4 form: {@code @After(phase = "package", type = CHILDREN)}, bound to {@code after:all} at the root. */
    private static final String AFTER_CHILDREN = "after-children-after-all";

    private static final String SAME_TRIGGER_CLAIM =
            "A goal declaring @After(type = CHILDREN) must aggregate like a goal declaring aggregator=true";

    /** What the legacy aggregator observes in a successful build: it runs once, on the root, after both children. */
    private static final Observation AGGREGATED_AFTER_CHILDREN =
            new Observation(true, "module a packaged, module b packaged", false, false);

    /** No {@code -b} or {@code -T} argument: Maven selects the single-threaded builder. */
    private static final List<String> SINGLE_THREADED = List.of();

    /** More than one thread without {@code -b}: Maven selects the legacy multithreaded builder. */
    private static final List<String> MULTI_THREADED = List.of("-T2");

    private static final List<String> CONCURRENT = List.of("-b", "concurrent", "-T2");

    /** The probe as a legacy aggregator, for a direct invocation on the command line. */
    private static final String FLAG_GOAL =
            "org.apache.maven.its.gh13762:probe-maven-plugin:1.0-SNAPSHOT:aggregator-probe";

    /** The probe declaring {@code @After(type = CHILDREN)}, for a direct invocation on the command line. */
    private static final String AFTER_CHILDREN_GOAL =
            "org.apache.maven.its.gh13762:probe-v4-maven-plugin:1.0-SNAPSHOT:probe";

    /** What the legacy aggregator observes when invoked directly: it runs once, on the root, before any packaging. */
    private static final Observation AGGREGATED_ON_DIRECT_INVOCATION =
            new Observation(true, "module a not packaged, module b not packaged", false, false);

    /**
     * The single-threaded builder defers both forms of aggregation until both children are built.
     */
    @Test
    void testSingleThreadedBuilderDefersAfterChildrenGoalLikeAggregator() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, "single-threaded", SINGLE_THREADED, FLAG);
        final Observation migrated = observe(reactor, "single-threaded", SINGLE_THREADED, AFTER_CHILDREN);

        // THEN
        assertEquals(AGGREGATED_AFTER_CHILDREN, legacy, "Unexpected legacy behavior");
        assertEquals(legacy, migrated, SAME_TRIGGER_CLAIM);
    }

    /**
     * Like {@link #testSingleThreadedBuilderDefersAfterChildrenGoalLikeAggregator()}, for the legacy multithreaded
     * builder, which also relies on {@code RootAggregatorExecutionPlan} to select the deferred goals.
     */
    @Test
    void testMultiThreadedBuilderDefersAfterChildrenGoalLikeAggregator() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, "multi-threaded", MULTI_THREADED, FLAG);
        final Observation migrated = observe(reactor, "multi-threaded", MULTI_THREADED, AFTER_CHILDREN);

        // THEN
        assertEquals(AGGREGATED_AFTER_CHILDREN, legacy, "Unexpected legacy behavior");
        assertEquals(legacy, migrated, SAME_TRIGGER_CLAIM);
    }

    /**
     * In a successful build, the concurrent builder runs both forms on the root after the children finish packaging.
     */
    @Test
    void testConcurrentBuilderRunsAfterChildrenGoalLikeAggregator() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, "concurrent", CONCURRENT, FLAG);
        final Observation migrated = observe(reactor, "concurrent", CONCURRENT, AFTER_CHILDREN);

        // THEN
        assertEquals(AGGREGATED_AFTER_CHILDREN, legacy, "Unexpected legacy behavior");
        assertEquals(legacy, migrated, SAME_TRIGGER_CLAIM);
    }

    /**
     * When child {@code b} fails, the concurrent builder suppresses both forms of aggregation on {@code after:all}.
     */
    @Test
    void testConcurrentBuilderSuppressesAfterChildrenGoalAfterChildFailureLikeAggregator() throws Exception {
        // GIVEN
        final Path reactor = prepare();
        final List<String> failChildB = List.of("-b", "concurrent", "-T2", "--fail-at-end", "-DfailModule=b");

        // WHEN
        final Observation legacy = observe(reactor, "concurrent-failure", failChildB, FLAG);
        final Observation migrated = observe(reactor, "concurrent-failure", failChildB, AFTER_CHILDREN);

        // THEN
        assertEquals(legacy, migrated, SAME_TRIGGER_CLAIM);
    }

    /**
     * Invoked directly on the command line, the single-threaded builder runs the legacy aggregator once, on the
     * root project. A goal is treated as aggregating by the task segment calculation, which must recognize the
     * Maven 4 goal by the same trigger.
     */
    @Test
    void testSingleThreadedBuilderRunsDirectlyInvokedAfterChildrenGoalOnceLikeAggregator() throws Exception {
        assertDirectInvocationLikeAggregator("single-threaded", SINGLE_THREADED);
    }

    /**
     * Like {@link #testSingleThreadedBuilderRunsDirectlyInvokedAfterChildrenGoalOnceLikeAggregator()}, for the
     * legacy multithreaded builder, which uses the same task segment calculation.
     */
    @Test
    void testMultiThreadedBuilderRunsDirectlyInvokedAfterChildrenGoalOnceLikeAggregator() throws Exception {
        assertDirectInvocationLikeAggregator("multi-threaded", MULTI_THREADED);
    }

    /**
     * Like {@link #testSingleThreadedBuilderRunsDirectlyInvokedAfterChildrenGoalOnceLikeAggregator()}, for the
     * concurrent builder, which calculates its task segments itself.
     */
    @Test
    void testConcurrentBuilderRunsDirectlyInvokedAfterChildrenGoalOnceLikeAggregator() throws Exception {
        assertDirectInvocationLikeAggregator("concurrent", CONCURRENT);
    }

    private void assertDirectInvocationLikeAggregator(final String builderLabel, final List<String> builderArguments)
            throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observeGoal(reactor, builderLabel, builderArguments, FLAG_GOAL);
        final Observation migrated = observeGoal(reactor, builderLabel, builderArguments, AFTER_CHILDREN_GOAL);

        // THEN
        assertEquals(AGGREGATED_ON_DIRECT_INVOCATION, legacy, "Unexpected legacy behavior");
        assertEquals(legacy, migrated, SAME_TRIGGER_CLAIM);
    }

    private Path prepare() throws Exception {
        final Path testDir = Gh13762Fixture.prepare(extractResources(RESOURCES), this::install);
        return testDir.resolve("reactor");
    }

    private void install(final Path project) throws Exception {
        final Verifier verifier = newVerifier(project);
        verifier.addCliArgument("install");
        verifier.execute();
        verifier.verifyErrorFreeLog();
    }

    /**
     * Builds the reactor up to {@code package} with the given builder arguments and profile, and returns what the
     * probe observed. Fails if module {@code a} was not packaged, see the class description.
     */
    private Observation observe(
            final Path reactor, final String builderLabel, final List<String> builderArguments, final String profile)
            throws Exception {
        final String log = "log-trigger-" + builderLabel + "-" + profile + ".txt";
        final List<String> arguments = new ArrayList<>(builderArguments);
        arguments.add("-P" + profile);
        arguments.add("package");
        final Observation observation = observeBuild(reactor, log, arguments);

        assertTrue(
                Files.exists(reactor.resolve("a/target/touched.txt")),
                "The build with profile " + profile + " (" + builderLabel + ") did not package module a,"
                        + " so it failed before the aggregation could be observed; see " + log);
        return observation;
    }

    /**
     * Invokes the given goal directly on the command line, without a lifecycle phase or profile, and returns what
     * the probe observed.
     */
    private Observation observeGoal(
            final Path reactor, final String builderLabel, final List<String> builderArguments, final String goal)
            throws Exception {
        final String goalName = goal.substring(goal.lastIndexOf(':') + 1);
        final String log = "log-trigger-direct-" + builderLabel + "-" + goalName + ".txt";
        final List<String> arguments = new ArrayList<>(builderArguments);
        arguments.add(goal);
        return observeBuild(reactor, log, arguments);
    }

    private Observation observeBuild(final Path reactor, final String log, final List<String> arguments)
            throws Exception {
        clean(reactor);

        final Verifier verifier = newVerifier(reactor);
        verifier.setForkJvm(true);
        verifier.setLogFileName(log);
        verifier.addCliArguments(arguments.toArray(String[]::new));
        boolean buildSucceeded;
        try {
            verifier.execute();
            verifier.verifyErrorFreeLog();
            buildSucceeded = true;
        } catch (VerificationException e) {
            buildSucceeded = false;
        }

        final Path rootProbe = reactor.resolve("target/probe.txt");
        final String seenByRootProbe = Files.exists(rootProbe) ? Files.readString(rootProbe).trim() : null;
        return new Observation(
                buildSucceeded,
                seenByRootProbe,
                Files.exists(reactor.resolve("a/target/probe.txt")),
                Files.exists(reactor.resolve("b/target/probe.txt")));
    }

    private void clean(final Path reactor) throws Exception {
        final Verifier verifier = newVerifier(reactor);
        for (String path : new String[] {"target", "a/target", "b/target"}) {
            verifier.deleteDirectory(path);
        }
    }
}
