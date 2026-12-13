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
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Checks the {@code @After} types besides {@code CHILDREN} in the concurrent builder, complementing
 * {@link MavenITgh13762AfterAllVsAggregatorTest}.
 * <ul>
 *   <li>{@code PROJECT}: section 3.5 of {@code src/site/markdown/aggregator-goals.md} proposes to replace a forked
 *       lifecycle, {@code @Execute(phase = "package")}, by {@code @After(phase = "package", type = PROJECT)}. A fork
 *       runs the phase, while the constraint only orders the goal relative to the phase if the phase is part of the
 *       build anyway. The planner rejects an ordering constraint that creates a cycle.</li>
 *   <li>{@code DEPENDENCIES}: the dependency-based workaround for aggregation is a reporting module that depends on
 *       the modules it reports on. The default lifecycle of the concurrent builder only makes a module wait for
 *       {@code ready} and {@code package} of its dependencies, not for their tests. The tests check whether a goal
 *       bound to {@code verify} in the reporting module sees its dependencies verified, with a plain Maven 3 goal
 *       and with a Maven 4 goal declaring {@code @After(phase = "verify", type = DEPENDENCIES)}. Module {@code b}
 *       delays its {@code verify} marker by five seconds, so that the result does not depend on timing.</li>
 * </ul>
 * <p>
 * Each probe writes what it observed to {@code target/probe.txt} of the module it runs in.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class MavenITgh13762AfterTypesTest extends AbstractMavenIntegrationTestCase {

    private static final String RESOURCES = "gh-13762-after-all-vs-aggregator";

    private static final String FORK_CLAIM = "Replacing @Execute(phase = \"package\") by"
            + " @After(phase = \"package\", type = PROJECT) must not change what the goal sees";

    private static final String REPORT_CLAIM =
            "A goal in a reporting module bound to verify must see all of its dependencies verified";

    private static final String BOTH_DEPENDENCIES_VERIFIED = "module a verified, module b verified";

    private static final String FORK_GOAL = "org.apache.maven.its.gh13762:probe-maven-plugin:1.0-SNAPSHOT:fork-probe";

    private static final String AFTER_PROJECT_GOAL =
            "org.apache.maven.its.gh13762:probe-v4-maven-plugin:1.0-SNAPSHOT:after-project-probe";

    /**
     * Fairness check: bound to a phase after {@code package}, the forking goal and its replacement both see their
     * module packaged. Expected to pass.
     */
    @Test
    void testAfterProjectReplacesForkWhenBoundAfterTargetPhase() throws Exception {
        // GIVEN
        final Path single = prepare("single");

        // WHEN
        final String forked = observe(single, "fork-at-verify", true, "-Pfork-at-verify", "verify");
        final String migrated = observe(single, "after-project-at-verify", true, "-Pafter-project-at-verify", "verify");

        // THEN
        assertEquals("own module packaged", forked, "Unexpected behavior of the forking goal");
        assertEquals(forked, migrated, FORK_CLAIM);
    }

    @Test
    void testConcurrentVerifyExecutesTheForkingGoalOnce() throws Exception {
        verifyConcurrentForkRunsOnce("fork-at-verify", "verify");
    }

    @Test
    void testConcurrentCompileRunsTheForkThroughPackage() throws Exception {
        verifyConcurrentForkRunsOnce("fork-at-compile", "compile");
    }

    @Test
    void testConcurrentPackageForksKeepEachModuleInItsOwnProject() throws Exception {
        Path single = prepare("single");
        Path reactor = Files.createTempDirectory(single.getParent(), "fork-reactor-");
        Files.writeString(
                reactor.resolve("pom.xml"),
                """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>org.apache.maven.its.gh13762</groupId>
                  <artifactId>fork-reactor</artifactId>
                  <version>1.0-SNAPSHOT</version>
                  <packaging>pom</packaging>
                  <modules>
                    <module>a</module>
                    <module>b</module>
                  </modules>
                </project>
                """);
        String modulePom = Files.readString(single.resolve("pom.xml"));
        List<String> modules = List.of("a", "b");
        for (String module : modules) {
            Path child = Files.createDirectory(reactor.resolve(module));
            Files.writeString(child.resolve("pom.xml"),
                    modulePom.replace("<artifactId>single</artifactId>", "<artifactId>" + module + "</artifactId>"));
        }

        Verifier verifier = newVerifier(reactor);
        verifier.setForkJvm(true);
        verifier.addCliArguments("-b", "concurrent", "-T2", "-Pfork-at-compile", "compile");
        verifier.execute();
        verifier.verifyErrorFreeLog();
        verifier.verifyTextInLog("with a thread count of 2");

        List<String> log = verifier.loadLogLines();
        for (String module : modules) {
            assertEquals(1L, log.stream()
                    .filter(line -> line.contains(":fork-probe (probe) @ " + module + " ---"))
                    .count());
            verifier.verifyTextInLog("fork-probe (probe) > package @ " + module + " >>>");
            assertEquals("own module packaged",
                    Files.readString(reactor.resolve(module).resolve("target/probe.txt")).trim());
        }
    }

    private void verifyConcurrentForkRunsOnce(String profile, String phase) throws Exception {
        Path single = prepare("single");
        String enabledProfile = "-P" + profile;
        assertEquals("own module packaged", observe(single, profile + "-default", false, enabledProfile, phase));

        clean(single);
        Verifier verifier = newVerifier(single);
        verifier.setForkJvm(true);
        verifier.addCliArguments("-b", "concurrent", "-T2", enabledProfile, phase);
        verifier.execute();
        verifier.verifyErrorFreeLog();

        List<String> log = verifier.loadLogLines();
        assertEquals(1L, log.stream()
                .filter(line -> line.contains(":fork-probe (probe) @ single ---"))
                .count(), "The concurrent build must run fork-probe exactly once");
        assertEquals(1L, log.stream()
                .filter(line -> line.contains(":touch (touch) @ single ---"))
                .count(), "The concurrent build must run the package goal exactly once");
        if ("compile".equals(phase)) {
            verifier.verifyTextInLog("fork-probe (probe) > package @ single >>>");
        }
        assertEquals("own module packaged", Files.readString(single.resolve("target/probe.txt")).trim());
    }

    @Test
    void testAfterProjectRejectsCycleWhenBoundBeforeTargetPhase() throws Exception {
        final Path single = prepare("single");
        final String profile = "-Pafter-project-at-compile";

        clean(single);
        final Verifier verifier = newVerifier(single);
        verifier.setForkJvm(true);
        verifier.setLogFileName("log-after-project-at-compile.txt");
        verifier.addCliArguments("-b", "concurrent", "-T2", profile, "package");

        assertThrows(VerificationException.class, verifier::execute);
        verifier.verifyTextInLog("Cyclic @After(PROJECT) ordering for probe-v4:after-project-probe");
        verifier.verifyTextInLog(
                "Phase 'compile' cannot wait for 'package' because 'package' already depends on 'compile'.");
        assertEquals("own module not packaged", observe(single, "after-project-compile-only", true, profile, "compile"));
    }

    /**
     * The forking goal runs {@code package} on direct invocation. The migrated goal sees the package output
     * when the command requests {@code package} before the goal.
     */
    @Test
    void testAfterProjectDoesNotForkOnDirectInvocation() throws Exception {
        // GIVEN
        final Path single = prepare("single");

        // WHEN
        final String forked = observe(single, "fork-cli", true, FORK_GOAL);
        final String migrated = observe(single, "after-project-cli", true, AFTER_PROJECT_GOAL);
        final String migratedAfterPackage =
                observe(single, "after-project-cli-with-package", true, "package", AFTER_PROJECT_GOAL);

        // THEN
        assertEquals("own module packaged", forked);
        assertEquals("own module not packaged", migrated);
        assertEquals("own module packaged", migratedAfterPackage);
    }

    /**
     * Fairness check: with the default builder, every module is built completely before the modules depending on it,
     * so a plain goal in the reporting module sees both dependencies verified. Expected to pass.
     */
    @Test
    void testReportingModuleSeesVerifiedDependenciesWithDefaultBuilder() throws Exception {
        // GIVEN
        final Path reporting = prepare("reporting");

        // WHEN
        final String observed = observe(reporting, "report-plain-default", false, "-Preport-plain", "verify");

        // THEN
        assertEquals(BOTH_DEPENDENCIES_VERIFIED, observed, REPORT_CLAIM);
    }

    /**
     * A legacy report bound to verify reads its dependencies' output before the build finishes.
     */
    @Test
    void testReportingModuleSeesVerifiedDependenciesWithConcurrentBuilder() throws Exception {
        Path reporting = prepare("reporting");
        clean(reporting);
        Verifier verifier = newVerifier(reporting);
        verifier.setForkJvm(true);
        verifier.addCliArguments("-b", "concurrent", "-T2", "-Preport-plain", "verify");
        verifier.execute();
        verifier.verifyErrorFreeLog();
        verifier.verifyTextInLog("with a thread count of 2");

        verifier.verifyFilePresent("a/target/verified.txt");
        verifier.verifyFilePresent("b/target/verified.txt");
        long reports = verifier.loadLogLines().stream()
                .filter(line -> line.contains(":report-probe (report) @ report ---"))
                .count();
        assertEquals(1L, reports, "The reporting goal must run once");
        assertEquals(
                BOTH_DEPENDENCIES_VERIFIED,
                Files.readString(reporting.resolve("report/target/probe.txt")).trim(),
                REPORT_CLAIM);
    }

    /**
     * With the concurrent builder, a Maven 4 goal declaring {@code @After(phase = "verify", type = DEPENDENCIES)}
     * waits for {@code verify} of the dependencies of its module. Expected to pass.
     */
    @Test
    void testReportingModuleWithAfterDependenciesSeesVerifiedDependencies() throws Exception {
        // GIVEN
        final Path reporting = prepare("reporting");

        // WHEN
        final String observed = observe(
                reporting, "report-after-dependencies", true, "-Preport-after-dependencies", "verify");

        // THEN
        assertEquals(BOTH_DEPENDENCIES_VERIFIED, observed, REPORT_CLAIM);
    }

    private Path prepare(final String fixture) throws Exception {
        final Path testDir = extractResources(RESOURCES);
        install(testDir.resolve("plugin"));
        install(testDir.resolve("plugin-v4"));
        return testDir.resolve(fixture);
    }

    private void install(final Path project) throws Exception {
        final Verifier verifier = newVerifier(project);
        verifier.addCliArgument("install");
        verifier.execute();
        verifier.verifyErrorFreeLog();
    }

    /**
     * Builds the given fixture and returns what the probe recorded: the content of {@code target/probe.txt} of the
     * module in which the probe runs ({@code single} or {@code report}), {@code "did not run"}, or
     * {@code "build failed"}.
     */
    private String observe(final Path fixture, final String label, final boolean concurrent, final String... args)
            throws Exception {
        final Path probe = Files.exists(fixture.resolve("report"))
                ? fixture.resolve("report/target/probe.txt")
                : fixture.resolve("target/probe.txt");
        clean(fixture);

        final Verifier verifier = newVerifier(fixture);
        verifier.setForkJvm(true);
        verifier.setLogFileName("log-" + label + ".txt");
        final List<String> arguments = new ArrayList<>();
        if (concurrent) {
            arguments.addAll(List.of("-b", "concurrent", "-T2"));
        }
        arguments.addAll(List.of(args));
        verifier.addCliArguments(arguments.toArray(String[]::new));
        try {
            verifier.execute();
            verifier.verifyErrorFreeLog();
        } catch (VerificationException e) {
            return "build failed";
        }
        return Files.exists(probe) ? Files.readString(probe).trim() : "did not run";
    }

    private void clean(final Path fixture) throws Exception {
        final Verifier verifier = newVerifier(fixture);
        for (String path : new String[] {"target", "a/target", "b/target", "report/target"}) {
            verifier.deleteDirectory(path);
        }
    }
}
