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
 * {@code @After(type = CHILDREN)} constraint ({@code BuildPlanExecutor.aggregatesChildren()}).
 * <p>
 * Each test builds the same reactor twice, with the probe bound to {@code after:all} at the root: once as a legacy
 * aggregator, once as a Maven 4 goal declaring {@code @After(phase = "package", type = CHILDREN)}. Both executions
 * disable inheritance, so the trigger is the only difference. The legacy behavior is the expected value.
 * <p>
 * Every build must also get as far as packaging module {@code a}, which no test lets fail. This keeps a build that
 * fails before any project runs from matching the legacy aggregator by accident, for example when it is suppressed
 * after a child failure.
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

    /**
     * The single-threaded builder defers the legacy aggregator until both children are built. The Maven 4 goal is
     * not deferred, because {@code RootAggregatorExecutionPlan} only checks the flag, so it runs before the children.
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

    private Path prepare() throws Exception {
        final Path testDir = extractResources(RESOURCES);
        install(testDir.resolve("plugin"));
        install(testDir.resolve("plugin-v4"));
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
        clean(reactor);

        final Verifier verifier = newVerifier(reactor);
        verifier.setForkJvm(true);
        verifier.setLogFileName("log-trigger-" + builderLabel + "-" + profile + ".txt");
        final List<String> arguments = new ArrayList<>(builderArguments);
        arguments.add("-P" + profile);
        arguments.add("package");
        verifier.addCliArguments(arguments.toArray(String[]::new));
        boolean buildSucceeded;
        try {
            verifier.execute();
            verifier.verifyErrorFreeLog();
            buildSucceeded = true;
        } catch (VerificationException e) {
            buildSucceeded = false;
        }

        assertTrue(
                Files.exists(reactor.resolve("a/target/touched.txt")),
                "The build with profile " + profile + " (" + builderLabel + ") did not package module a,"
                        + " so it failed before the aggregation could be observed; see log-trigger-" + builderLabel
                        + "-" + profile + ".txt");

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
