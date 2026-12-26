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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration coverage for gh-14383: command-line tasks after a clean boundary
 * must keep their executions and order under the concurrent builder, without
 * losing the intentional deduplication of monotonic overlapping lifecycle phases.
 */
class MavenITgh14383ConcurrentCleanTest extends AbstractMavenIntegrationTestCase {

    private static final String RESOURCES = "gh-14383-concurrent-clean";
    private static final Pattern HEADER = Pattern.compile(
            "--- ([^:]+):[^:]+:([^\\s(]+) \\([^)]*\\) @ (\\S+) ---");

    @Test
    void testCompileCleanCompileLeavesClassesAndRunsBothCompilations() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "compile", "clean", "compile");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "compiler:compile"), goal("clean-last", "clean:clean"), goal("clean-last", "compiler:compile")),
                goals(verifier, Set.of("compiler:compile", "clean:clean")),
                "compile must run before and after clean");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")), "compiled class must remain present");
    }

    @Test
    void testCleanCompileCleanRunsBothCleansAndDeletesClasses() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "clean", "compile", "clean");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "clean:clean"), goal("clean-last", "compiler:compile"), goal("clean-last", "clean:clean")),
                goals(verifier, Set.of("compiler:compile", "clean:clean")),
                "both requested clean phases, including the trailing one, must execute in order");
        assertFalse(Files.exists(testDir.resolve("target/classes/demo/A.class")), "trailing clean must remove compiled classes");
    }

    @Test
    void testPackageCleanPackageRebuildsAndKeepsJar() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "package", "clean", "package");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "jar:jar"),
                        goal("clean-last", "clean:clean"),
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "jar:jar")),
                goals(verifier, Set.of("compiler:compile", "jar:jar", "clean:clean")),
                "package must execute completely before and after clean");
        assertTrue(Files.isRegularFile(testDir.resolve("target/clean-last-1.jar")), "rebuilt jar must be present");
    }

    @Test
    void testTestCleanSiteGeneratesSiteAfterClean() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "test", "clean", "site");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "surefire:test"), goal("clean-last", "clean:clean"), goal("clean-last", "site:site")),
                goals(verifier, Set.of("surefire:test", "clean:clean", "site:site")),
                "site must execute after clean rather than racing with it");
        assertTrue(Files.isRegularFile(testDir.resolve("target/site/index.html")), "generated site must survive clean");
    }

    @Test
    void testTestCleanTestRunsTestPhaseTwice() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "test", "clean", "test");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "surefire:test"), goal("clean-last", "clean:clean"), goal("clean-last", "surefire:test")),
                goals(verifier, Set.of("surefire:test", "clean:clean")),
                "test must execute on both sides of clean");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")), "classes must be rebuilt after clean");
    }

    @Test
    void testExplicitCleanGoalBetweenCompilesIsOrderedBoundary() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments(
                "-b",
                "concurrent",
                "compile",
                "org.apache.maven.plugins:maven-clean-plugin:3.5.0:clean",
                "compile");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "compiler:compile"), goal("clean-last", "clean:clean"), goal("clean-last", "compiler:compile")),
                goals(verifier, Set.of("compiler:compile", "clean:clean")),
                "an explicit clean-plugin goal must act as a boundary between compile tasks");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")), "compilation after explicit clean goal must remain");
    }

    @Test
    void testVerifyCleanVerifyRebuildsArtifacts() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "verify", "clean", "verify");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "jar:jar"),
                        goal("clean-last", "clean:clean"),
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "jar:jar")),
                goals(verifier, Set.of("compiler:compile", "jar:jar", "clean:clean")),
                "verify must rebuild after clean");
        assertTrue(Files.isRegularFile(testDir.resolve("target/clean-last-1.jar")));
    }

    @Test
    void testCompileCleanTestRecompilesBeforeTest() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "compile", "clean", "test");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "clean:clean"),
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "surefire:test")),
                goals(verifier, Set.of("compiler:compile", "clean:clean", "surefire:test")),
                "test after clean must recompile before running surefire");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")));
    }

    @Test
    void testMultipleCleanBoundariesPreserveAllOccurrences() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "compile", "clean", "compile", "clean", "compile");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "clean:clean"),
                        goal("clean-last", "compiler:compile"),
                        goal("clean-last", "clean:clean"),
                        goal("clean-last", "compiler:compile")),
                goals(verifier, Set.of("compiler:compile", "clean:clean")),
                "all interleaved compile/clean occurrences must execute");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")));
    }

    @Test
    void testExplicitCleanPrefixGoalIsOrderedBoundary() throws Exception {
        Path testDir = extractResources(RESOURCES + "/prefix");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "compile", "clean:clean", "compile");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "compiler:compile"), goal("clean-last", "clean:clean"), goal("clean-last", "compiler:compile")),
                goals(verifier, Set.of("compiler:compile", "clean:clean")),
                "prefix-resolved clean goal must act as a boundary");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")));
    }

    @Test
    void testCompileCleanCompileRecompilesEveryReactorModuleAcrossThreadCounts() throws Exception {
        Path source = extractResources(RESOURCES + "/multi");
        for (String threads : List.of("1", "2", "4", "1C")) {
            Path testDir = copyDirectory(source, source.resolveSibling("multi-thread-" + threads));
            Verifier verifier = newVerifier(testDir);
            verifier.setAutoclean(false);
            verifier.addCliArguments("-b", "concurrent", "-T" + threads, "compile", "clean", "compile");
            verifier.execute();
            verifier.verifyErrorFreeLog();

            List<String> observed = goals(verifier, Set.of("compiler:compile", "clean:clean")).stream()
                    .map(TestGoal::key)
                    .toList();
            for (String module : List.of("a", "b")) {
                assertEquals(
                        List.of(module + ":compiler:compile", module + ":clean:clean", module + ":compiler:compile"),
                        observed.stream().filter(g -> g.startsWith(module + ":")).toList(),
                        module + " must compile, clean, then compile again with -T" + threads);
            }
            assertTrue(Files.isRegularFile(testDir.resolve("a/target/classes/demo/A.class")));
            assertTrue(Files.isRegularFile(testDir.resolve("b/target/classes/demo/B.class")));
        }
    }

    @Test
    void testFailedModuleDoesNotBlockIndependentModuleAcrossCleanBoundary() throws Exception {
        Path source = extractResources(RESOURCES + "/failure");
        for (String option : List.of("--fail-at-end", "--fail-never")) {
            String suffix = option.substring(2);
            Path testDir = copyDirectory(source, source.resolveSibling("failure-" + suffix));
            Verifier verifier = newVerifier(testDir);
            verifier.setAutoclean(false);
            verifier.addCliArguments("-b", "concurrent", "-T1", option, "compile", "clean", "compile");
            try {
                verifier.execute();
            } catch (VerificationException e) {
                // expected: the bad module fails its compilation
            }

            List<TestGoal> observed = goals(verifier, Set.of("compiler:compile", "clean:clean"));
            List<String> good =
                    observed.stream().filter(g -> g.module().equals("good")).map(TestGoal::key).toList();
            assertEquals(
                    List.of("good:compiler:compile", "good:clean:clean", "good:compiler:compile"),
                    good,
                    option + ": independent module must complete all generations after another module fails");
            assertTrue(
                    Files.isRegularFile(testDir.resolve("good/target/classes/demo/Good.class")),
                    option + ": independent module must be rebuilt after clean");
            assertTrue(
                    observed.stream().anyMatch(g -> g.module().equals("bad") && g.goal().equals("compiler:compile")),
                    option + ": failing module must attempt compilation");
            assertFalse(
                    observed.stream().anyMatch(g -> g.module().equals("bad") && g.goal().equals("clean:clean")),
                    option + ": failing module must not clean after its compile failed");
            assertFalse(
                    Files.exists(testDir.resolve("bad/target/classes/demo/Broken.class")),
                    option + ": failing module must not produce a class");
        }
    }

    private static Path copyDirectory(Path source, Path target) throws IOException {
        if (Files.exists(target)) {
            try (Stream<Path> walk = Files.walk(target)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.delete(path);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
            }
        }
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path path : walk.toList()) {
                Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                } else {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return target;
    }

    @Test
    void testCompilePackageStillDeduplicatesCompilation() throws Exception {
        Path testDir = extractResources(RESOURCES + "/basic");
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.addCliArguments("-b", "concurrent", "compile", "package");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of(goal("clean-last", "compiler:compile"), goal("clean-last", "jar:jar")),
                goals(verifier, Set.of("compiler:compile", "jar:jar")),
                "monotonic compile+package overlap must remain deduplicated");
        assertTrue(Files.isRegularFile(testDir.resolve("target/classes/demo/A.class")));
        assertTrue(Files.isRegularFile(testDir.resolve("target/clean-last-1.jar")));
    }

    private static List<TestGoal> goals(Verifier verifier, Set<String> wanted) throws Exception {
        return verifier.loadLogLines().stream()
                .map(HEADER::matcher)
                .filter(Matcher::find)
                .map(m -> goal(m.group(3), m.group(1) + ":" + m.group(2)))
                .filter(g -> wanted.contains(g.goal()))
                .toList();
    }

    private static TestGoal goal(String module, String goal) {
        return new TestGoal(module, goal);
    }

    private record TestGoal(String module, String goal) {
        String key() {
            return module + ":" + goal;
        }
    }
}
