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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compares legacy aggregation, plain {@code after:all} hooks, and {@code @After(type = CHILDREN)} goals
 * for <a href="https://github.com/apache/maven/issues/13762">#13762</a>.
 * <p>
 * Each test builds the same reactor twice with the concurrent builder. Tests for plain hooks check the
 * expected behavior of each form. Tests for {@code @After(type = CHILDREN)} check parity with the legacy aggregator.
 * The tests cover the default lifecycle, direct goal invocation, and the {@code site} lifecycle. Tests for a goal
 * bound to a hook of a phase, such as {@code after:package}, check parity with the same goal bound to
 * {@code after:all}; the legacy builders only defer aggregation on {@code after:all}, see
 * {@code RootAggregatorExecutionPlan.isDeferredPhase}.
 * <p>
 * The probe writes {@code target/probe.txt} into the module it runs in, recording which of the child modules
 * {@code a} and {@code b} had completed their {@code package} phase at that moment, for example
 * {@code module a packaged, module b not packaged}.
 * <p>
 * The reactor builds run in a forked JVM and each test has a timeout, so that a build that never finishes fails
 * the test instead of blocking the whole suite, and the hanging Maven process can be inspected with {@code jstack}.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class MavenITgh13762AfterAllVsAggregatorTest extends AbstractMavenIntegrationTestCase {

    private static final String RESOURCES = "gh-13762-after-all-vs-aggregator";

    /** Legacy form: {@code aggregator = true}, bound to {@code package}. */
    private static final String LEGACY = "aggregator-flag";

    /** Plain hook inherited by the child modules. */
    private static final String AFTER_ALL_INHERITED = "after-all";

    /** Migrated form with {@code <inherited>false</inherited>}, as required by section 3.2 of the specification. */
    private static final String MIGRATED = "after-all-not-inherited";

    /** Migrated form proposed instead: a Maven 4 goal with {@code @After(phase = "package", type = CHILDREN)}. */
    private static final String MIGRATED_WITH_AFTER_CHILDREN = "after-children";

    /** Legacy form in the {@code site} lifecycle: {@code aggregator = true}, bound to {@code site}. */
    private static final String LEGACY_SITE = "aggregator-flag-site";

    /** Proposed form in the {@code site} lifecycle: a Maven 4 goal with {@code @After(phase = "site", ...)}. */
    private static final String MIGRATED_WITH_AFTER_CHILDREN_SITE = "after-children-site";

    /** The probe as a legacy aggregator, for a direct invocation on the command line. */
    private static final String LEGACY_GOAL =
            "org.apache.maven.its.gh13762:probe-maven-plugin:1.0-SNAPSHOT:aggregator-probe";

    /** The probe without the {@code aggregator} flag, which is what remains of a goal migrated to {@code after:all}. */
    private static final String PLAIN_GOAL = "org.apache.maven.its.gh13762:probe-maven-plugin:1.0-SNAPSHOT:probe";

    /** The probe declaring {@code @After(type = CHILDREN)}, for a direct invocation on the command line. */
    private static final String AFTER_CHILDREN_GOAL =
            "org.apache.maven.its.gh13762:probe-v4-maven-plugin:1.0-SNAPSHOT:probe";

    /** The goal declaring {@code @After(type = CHILDREN)}, bound to {@code after:all} at the root, not inherited. */
    private static final String AFTER_CHILDREN_ON_AFTER_ALL = "after-children-after-all";

    /** The same goal bound to the hook {@code after:package} at the root, not inherited. */
    private static final String AFTER_CHILDREN_ON_AFTER_PACKAGE = "after-children-after-package";

    private static final String PHASE_HOOK_CLAIM = "A goal declaring @After(type = CHILDREN) must aggregate on the hook"
            + " after:package as it does on after:all";

    private static final String AFTER_CHILDREN_CLAIM = "Replacing aggregator=true by @After(type = CHILDREN) must not"
            + " change whether, where and when the goal runs";

    /**
     * Fairness check: in a successful build, the migrated form behaves like the legacy aggregator. Expected to pass.
     */
    @Test
    void testMigrationKeepsBehaviorInSuccessfulBuild() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "package");
        final Observation migrated = observe(reactor, MIGRATED, "package");

        // THEN
        assertEquals(
                new Observation(true, "module a packaged, module b packaged", false, false),
                legacy,
                "Unexpected legacy behavior");
        assertEquals(legacy, migrated, "A root-only hook sees the same outputs after a successful package build");
    }

    /**
     * The child modules each run the hook they inherit from the root POM.
     */
    @Test
    void testInheritedAfterAllHookRunsInChildProjects() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "package");
        final Observation migrated = observe(reactor, AFTER_ALL_INHERITED, "package");

        // THEN
        assertEquals(new Observation(true, "module a packaged, module b packaged", false, false), legacy);
        assertEquals(new Observation(true, "module a packaged, module b packaged", true, true), migrated);
    }

    /**
     * When child {@code b} fails, the plain cleanup hook runs and sees only the output from child {@code a}.
     */
    @Test
    void testAfterAllHookRunsAfterChildFailure() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "package", "--fail-at-end", "-DfailModule=b");
        final Observation migrated = observe(reactor, MIGRATED, "package", "--fail-at-end", "-DfailModule=b");

        // THEN
        assertEquals(new Observation(false, null, false, false), legacy);
        assertEquals(new Observation(false, "module a packaged, module b not packaged", false, false), migrated);
    }

    /**
     * The default lifecycle runs the plain hook when the build ends at {@code compile}.
     */
    @Test
    void testAfterAllHookRunsWhenPackageIsNotRequested() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "compile");
        final Observation migrated = observe(reactor, MIGRATED, "compile");

        // THEN
        assertEquals(new Observation(true, null, false, false), legacy);
        assertEquals(new Observation(true, "module a not packaged, module b not packaged", false, false), migrated);
    }

    /**
     * In a successful build, the goal declaring {@code @After(type = CHILDREN)} runs once on the root project after
     * both children, although it is declared in the parent POM without disabling inheritance.
     */
    @Test
    void testMigrationToAfterChildrenKeepsBehaviorInSuccessfulBuild() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "package");
        final Observation migrated = observe(reactor, MIGRATED_WITH_AFTER_CHILDREN, "package");

        // THEN
        assertEquals(legacy, migrated, AFTER_CHILDREN_CLAIM);
    }

    /**
     * When a child fails, the goal declaring {@code @After(type = CHILDREN)} does not run, like the legacy
     * aggregator.
     */
    @Test
    void testMigrationToAfterChildrenKeepsBehaviorWhenChildFails() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "package", "--fail-at-end", "-DfailModule=b");
        final Observation migrated =
                observe(reactor, MIGRATED_WITH_AFTER_CHILDREN, "package", "--fail-at-end", "-DfailModule=b");

        // THEN
        assertEquals(legacy, migrated, AFTER_CHILDREN_CLAIM);
    }

    /**
     * When the build does not reach the bound phase, the goal declaring {@code @After(type = CHILDREN)} does not run,
     * like the legacy aggregator, because the binding keeps the phase that the aggregation needs.
     */
    @Test
    void testMigrationToAfterChildrenKeepsBehaviorWhenBoundPhaseIsNotReached() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY, "compile");
        final Observation migrated = observe(reactor, MIGRATED_WITH_AFTER_CHILDREN, "compile");

        // THEN
        assertEquals(legacy, migrated, AFTER_CHILDREN_CLAIM);
    }

    /**
     * A goal declaring {@code @After(type = CHILDREN)} bound to the hook {@code after:package} at the root runs once,
     * after both children, as it does when bound to {@code after:all}.
     */
    @Test
    void testAfterChildrenGoalOnPhaseHookAggregatesLikeOnAfterAll() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation onAfterAll = observe(reactor, AFTER_CHILDREN_ON_AFTER_ALL, "package");
        final Observation onPhaseHook = observe(reactor, AFTER_CHILDREN_ON_AFTER_PACKAGE, "package");

        // THEN
        assertEquals(
                new Observation(true, "module a packaged, module b packaged", false, false),
                onAfterAll,
                "Unexpected behavior on after:all");
        assertEquals(onAfterAll, onPhaseHook, PHASE_HOOK_CLAIM);
    }

    /**
     * An {@code after:*} hook runs for cleanup even when earlier work failed. When child {@code b} fails, the goal
     * declaring {@code @After(type = CHILDREN)} must still not aggregate on {@code after:package}, as on
     * {@code after:all}, instead of collecting the output of module {@code a} alone.
     */
    @Test
    void testAfterChildrenGoalOnPhaseHookIsSuppressedAfterChildFailureLikeOnAfterAll() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation onAfterAll =
                observe(reactor, AFTER_CHILDREN_ON_AFTER_ALL, "package", "--fail-at-end", "-DfailModule=b");
        assertModuleAPackaged(reactor, AFTER_CHILDREN_ON_AFTER_ALL);
        final Observation onPhaseHook =
                observe(reactor, AFTER_CHILDREN_ON_AFTER_PACKAGE, "package", "--fail-at-end", "-DfailModule=b");
        assertModuleAPackaged(reactor, AFTER_CHILDREN_ON_AFTER_PACKAGE);

        // THEN
        assertEquals(new Observation(false, null, false, false), onAfterAll, "Unexpected behavior on after:all");
        assertEquals(onAfterAll, onPhaseHook, PHASE_HOOK_CLAIM);
    }

    /**
     * A build that fails before any project runs would also leave the probe silent. Module {@code a} never fails, so
     * its package marker shows that the build got as far as the aggregation.
     */
    private static void assertModuleAPackaged(final Path reactor, final String profile) {
        assertTrue(
                Files.exists(reactor.resolve("a/target/touched.txt")),
                "The build with profile " + profile + " did not package module a, so it failed before the"
                        + " aggregation could be observed");
    }

    /**
     * Invoked directly on the command line (together with {@code validate}, see {@link #observeGoal}), the legacy
     * aggregator runs once, on the root project. A binding to {@code after:all} plays no role in a direct invocation,
     * so the migrated goal runs in every module.
     */
    @Test
    void testDirectInvocationOfPlainGoalRunsInAllProjects() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observeGoal(reactor, "cli-legacy", LEGACY_GOAL);
        final Observation migrated = observeGoal(reactor, "cli-plain", PLAIN_GOAL);

        // THEN
        assertEquals(new Observation(true, "module a not packaged, module b not packaged", false, false), legacy);
        assertEquals(new Observation(true, "module a not packaged, module b not packaged", true, true), migrated);
    }

    /**
     * A direct invocation of a goal declaring {@code @After(type = CHILDREN)} runs once on the root project,
     * like a legacy aggregator. The direct invocation does not request the goal's lifecycle phase.
     */
    @Test
    void testDirectInvocationOfAfterChildrenMigrationRunsOnlyOnRootProject() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observeGoal(reactor, "cli-legacy", LEGACY_GOAL);
        final Observation migrated = observeGoal(reactor, "cli-after-children", AFTER_CHILDREN_GOAL);

        // THEN
        assertRootOnly(migrated);
        assertEquals(legacy, migrated, AFTER_CHILDREN_CLAIM);
    }

    @Test
    void testStandaloneAfterChildrenGoalRunsOnlyOnRootProject() throws Exception {
        final Path reactor = prepare();

        final Observation legacy = observeBuild(reactor, "standalone-legacy", List.of(LEGACY_GOAL));
        final Observation migrated = observeBuild(reactor, "standalone-after-children", List.of(AFTER_CHILDREN_GOAL));

        assertRootOnly(migrated);
        assertEquals(legacy, migrated, AFTER_CHILDREN_CLAIM);
    }

    private static void assertRootOnly(Observation migrated) {
        assertTrue(migrated.buildSucceeded());
        assertNotNull(migrated.seenByRootProbe());
        assertFalse(migrated.probeRanInModuleA() || migrated.probeRanInModuleB());
    }

    /**
     * An aggregator bound to {@code site} runs once, on the root project, after the children. The {@code site}
     * lifecycle has no {@code all} phase, so a goal migrated to {@code after:all} never runs in {@code mvn site}.
     * The children are not packaged in this build; what matters is whether and where the goal runs.
     */
    @Test
    void testAfterAllHookIsOutsideSiteLifecycle() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY_SITE, "site");
        final Observation migrated = observe(reactor, MIGRATED, "site");

        // THEN
        assertEquals(new Observation(true, "module a not packaged, module b not packaged", false, false), legacy);
        assertEquals(new Observation(true, null, false, false), migrated);
    }

    /**
     * An aggregator bound to {@code site} runs once, on the root project, after the children. The goal declaring
     * {@code @After(phase = "site", type = CHILDREN)}, bound to {@code site}, behaves the same once the concurrent
     * builder gives such goals the aggregation semantics.
     */
    @Test
    void testAfterChildrenMigrationKeepsBehaviorInSiteLifecycle() throws Exception {
        // GIVEN
        final Path reactor = prepare();

        // WHEN
        final Observation legacy = observe(reactor, LEGACY_SITE, "site");
        final Observation migrated = observe(reactor, MIGRATED_WITH_AFTER_CHILDREN_SITE, "site");

        // THEN
        assertEquals(legacy, migrated, AFTER_CHILDREN_CLAIM);
    }

    /**
     * What a single build of the reactor showed about the probe goal.
     *
     * @param buildSucceeded whether the Maven build succeeded
     * @param seenByRootProbe what the probe recorded on the root project, or {@code null} if it did not run there
     * @param probeRanInModuleA whether the probe also ran in module {@code a}
     * @param probeRanInModuleB whether the probe also ran in module {@code b}
     */
    record Observation(
            boolean buildSucceeded, String seenByRootProbe, boolean probeRanInModuleA, boolean probeRanInModuleB) {

        @Override
        public String toString() {
            return (buildSucceeded ? "build succeeded" : "build failed")
                    + "; probe in root: " + (seenByRootProbe == null ? "did not run" : "ran, saw " + seenByRootProbe)
                    + "; probe in module a: " + (probeRanInModuleA ? "ran" : "did not run")
                    + "; probe in module b: " + (probeRanInModuleB ? "ran" : "did not run");
        }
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
     * Builds the reactor up to the given phase, with the given profile active.
     */
    private Observation observe(final Path reactor, final String profile, final String phase, final String... args)
            throws Exception {
        final List<String> arguments = new ArrayList<>();
        arguments.add("-P" + profile);
        arguments.addAll(List.of(args));
        arguments.add(phase);
        return observeBuild(reactor, profile + "-" + phase, arguments);
    }

    /**
     * Invokes the given goal directly on the command line, without a profile. The goal is preceded by
     * {@code validate}, which adds a non-aggregating task segment with all projects of the reactor.
     */
    private Observation observeGoal(final Path reactor, final String label, final String goal) throws Exception {
        return observeBuild(reactor, label, List.of("validate", goal));
    }

    private Observation observeBuild(final Path reactor, final String label, final List<String> arguments)
            throws Exception {
        clean(reactor);

        final Verifier verifier = newVerifier(reactor);
        verifier.setForkJvm(true);
        verifier.setLogFileName("log-" + label + ".txt");
        verifier.addCliArguments("-b", "concurrent", "-T2");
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
