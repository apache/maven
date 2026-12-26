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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Integration coverage for reactor plugins across concurrent clean boundaries.
 *
 * <p>The fixture builds a Maven plugin in the same reactor that consumes it. Correct clean-boundary isolation keeps
 * reactor plugins ready for their consumer in every generation without activating unrequested install/deploy phases,
 * and without reusing a plugin artifact from before a clean boundary.</p>
 */
class MavenITgh14383ReactorPluginTest extends AbstractMavenIntegrationTestCase {

    private static final String RESOURCES = "gh-14383-reactor-plugin";
    private static final String GROUP = "phase6.reactor";
    private static final String PLUGIN_ARTIFACT = "phase6-maven-plugin";
    private static final String VERSION = "1.0";
    private static final Pattern HEADER = Pattern.compile("--- ([^:]+):[^:]+:([^\\s(]+) \\([^)]*\\) @ (\\S+) ---");

    @Test
    void testFreshReactorPluginCommandsDoNotInstallOrDeploy() throws Exception {
        List<CommandCase> cases = List.of(
                new CommandCase("clean package", List.of("clean", "package"), Map.of("mark", 1, "compile", 2)),
                new CommandCase(
                        "compile clean compile",
                        List.of("compile", "clean", "compile"),
                        Map.of("mark", 2, "compile", 4)),
                new CommandCase(
                        "package clean package",
                        List.of("package", "clean", "package"),
                        Map.of("mark", 2, "compile", 4)),
                new CommandCase("test clean test", List.of("test", "clean", "test"), Map.of("mark", 2, "compile", 4)),
                new CommandCase(
                        "verify clean verify", List.of("verify", "clean", "verify"), Map.of("mark", 2, "compile", 4)));

        for (CommandCase commandCase : cases) {
            Path testDir = freshFixture("basic", "fresh-" + slug(commandCase.label));
            Verifier verifier = newVerifierFor(testDir);
            executeConcurrent(verifier, testDir, "1", List.of(), commandCase.goals.toArray(String[]::new));

            verifier.verifyErrorFreeLog();
            assertNoInstallOrDeploy(verifier, testDir);
            assertNoLocalReactorArtifacts(verifier);
            assertMarker(testDir.resolve("app/target/app-marker.txt"), "phase6-marker:app-marker");
            List<TestGoal> relevant = relevantGoals(verifier);
            assertGoalCount(relevant, "phase6:mark", commandCase.expectedCounts.get("mark"), commandCase.label);
            assertGoalCount(relevant, "compiler:compile", commandCase.expectedCounts.get("compile"), commandCase.label);
            assertGoalCount(relevant, "plugin:descriptor", commandCase.expectedCounts.get("mark"), commandCase.label);
            assertTrue(
                    Files.isRegularFile(testDir.resolve("app/target/classes/demo/App.class")),
                    commandCase.label + ": consumer classes must be present after final generation");

            // Every consumer execution must follow the reactor plugin build (and rebuild after clean).
            List<TestGoal> marks = goalsMatching(verifier, Set.of("phase6:mark"));
            for (int i = 0; i < marks.size(); i++) {
                int markIndex = marks.get(i).index;
                long pluginDescriptorsBefore = verifier.loadLogLines().stream()
                        .limit(indexOfLogLine(verifier, markIndex))
                        .filter(line -> line.contains("plugin:")
                                && line.contains(":descriptor")
                                && line.contains("@ phase6-maven-plugin"))
                        .count();
                assertTrue(
                        pluginDescriptorsBefore >= i + 1,
                        commandCase.label + ": plugin must build to READY before consumer execution #" + (i + 1));
            }
        }
    }

    @Test
    void testDifferentReactorPluginGoalBindingsBeforeAndAfterClean() throws Exception {
        Path testDir = freshFixture("basic", "different-bindings");
        Path appPom = testDir.resolve("app/pom.xml");
        String pom = Files.readString(appPom);
        String packageExecution = "          <execution>\n"
                + "            <id>bind-package-mark</id>\n"
                + "            <phase>package</phase>\n"
                + "            <goals><goal>mark</goal></goals>\n"
                + "            <configuration><markerName>package-marker</markerName></configuration>\n"
                + "          </execution>\n";
        Files.writeString(appPom, pom.replace("        </executions>", packageExecution + "        </executions>"));

        Verifier verifier = newVerifierFor(testDir);
        executeConcurrent(verifier, testDir, "1", List.of(), "package", "clean", "package");
        verifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(verifier, testDir);
        assertNoLocalReactorArtifacts(verifier);
        List<TestGoal> relevant = relevantGoals(verifier);
        assertGoalCount(relevant, "phase6:mark", 4, "different goal bindings");
        assertGoalCount(relevant, "plugin:descriptor", 2, "different goal bindings");
        assertMarker(testDir.resolve("app/target/app-marker.txt"), "phase6-marker:app-marker");
        assertMarker(testDir.resolve("app/target/package-marker.txt"), "phase6-marker:package-marker");

        List<TestGoal> marks = goalsMatching(verifier, Set.of("phase6:mark"));
        for (int i = 0; i < marks.size(); i++) {
            int markIndex = marks.get(i).index;
            long descriptorsBefore = relevant.stream()
                    .filter(g -> g.index < markIndex && g.goal().equals("plugin:descriptor"))
                    .count();
            long expected = i / 2 + 1;
            assertTrue(
                    descriptorsBefore >= expected,
                    "reactor plugin must rebuild before goal binding #" + (i + 1));
        }
    }

    @Test
    void testRepeatedCleanBoundariesExplicitCleanGoalAndInitialize() throws Exception {
        Path repeatedDir = freshFixture("basic", "repeated-clean");
        Verifier repeated = newVerifierFor(repeatedDir);
        executeConcurrent(repeated, repeatedDir, "1", List.of(), "compile", "clean", "compile", "clean", "compile");
        repeated.verifyErrorFreeLog();
        assertNoInstallOrDeploy(repeated, repeatedDir);
        assertNoLocalReactorArtifacts(repeated);
        List<TestGoal> repeatedGoals = relevantGoals(repeated);
        assertGoalCount(repeatedGoals, "phase6:mark", 3, "repeated clean boundaries");
        assertGoalCount(repeatedGoals, "compiler:compile", 6, "repeated clean boundaries");
        assertGoalCount(repeatedGoals, "clean:clean", 6, "repeated clean boundaries");
        assertMarker(repeatedDir.resolve("app/target/app-marker.txt"), "phase6-marker:app-marker");

        Path explicitDir = freshFixture("basic", "explicit-clean-goal");
        Verifier explicit = newVerifierFor(explicitDir);
        executeConcurrent(
                explicit,
                explicitDir,
                "1",
                List.of(),
                "compile",
                "org.apache.maven.plugins:maven-clean-plugin:3.5.0:clean",
                "compile");
        explicit.verifyErrorFreeLog();
        assertNoInstallOrDeploy(explicit, explicitDir);
        assertNoLocalReactorArtifacts(explicit);
        List<TestGoal> explicitGoals = relevantGoals(explicit);
        assertGoalCount(explicitGoals, "phase6:mark", 2, "explicit clean goal");
        assertGoalCount(explicitGoals, "compiler:compile", 4, "explicit clean goal");
        assertGoalCount(explicitGoals, "clean:clean", 3, "explicit clean goal");

        Path initializeDir = freshFixture("basic", "initialize");
        Verifier initialize = newVerifierFor(initializeDir);
        executeConcurrent(initialize, initializeDir, "1", List.of(), "initialize");
        initialize.verifyErrorFreeLog();
        assertNoInstallOrDeploy(initialize, initializeDir);
        assertNoLocalReactorArtifacts(initialize);
        List<TestGoal> initializeGoals = relevantGoals(initialize);
        assertGoalCount(initializeGoals, "plugin:descriptor", 1, "initialize reactor plugin build");
        assertGoalCount(initializeGoals, "compiler:compile", 1, "initialize reactor plugin build");
        assertGoalCount(initializeGoals, "phase6:mark", 0, "initialize must not reach consumer plugin binding");
    }

    @Test
    void testParallelThreadCountsKeepReactorPluginReadyWithoutInstallDeploy() throws Exception {
        for (String threads : List.of("1", "2", "4", "1C")) {
            Path testDir = freshFixture("basic", "threads-" + threads);
            Verifier verifier = newVerifierFor(testDir);
            executeConcurrent(verifier, testDir, threads, List.of(), "compile", "clean", "compile");
            verifier.verifyErrorFreeLog();
            assertNoInstallOrDeploy(verifier, testDir);
            assertNoLocalReactorArtifacts(verifier);
            List<TestGoal> relevant = relevantGoals(verifier);
            assertGoalCount(relevant, "phase6:mark", 2, "-T" + threads);
            assertGoalCount(relevant, "compiler:compile", 4, "-T" + threads);
            assertGoalCount(relevant, "plugin:descriptor", 2, "-T" + threads);
            assertMarker(testDir.resolve("app/target/app-marker.txt"), "phase6-marker:app-marker");
        }
    }

    @Test
    void testPositiveInstallAndDeployControls() throws Exception {
        Path installDir = freshFixture("basic", "positive-install");
        Verifier install = newVerifierFor(installDir);
        executeConcurrent(install, installDir, "1", List.of(), "install");
        install.verifyErrorFreeLog();
        List<String> installedModules = goalsMatching(install, Set.of("install:install")).stream()
                .map(TestGoal::module)
                .toList();
        assertEquals(List.of("reactor-parent", PLUGIN_ARTIFACT, "app"), installedModules, "explicit install must run");
        assertTrue(goalsMatching(install, Set.of("deploy:deploy")).isEmpty(), "install must not deploy");
        assertFalse(hasDeployFiles(installDir), "install must not write deployment repository files");
        assertTrue(
                Files.isRegularFile(install.getLocalRepository().resolve("phase6/reactor/app/1.0/app-1.0.jar")),
                "explicit install must write the consumer artifact to the local repository");

        Path deployDir = freshFixture("basic", "positive-deploy");
        Verifier deploy = newVerifierFor(deployDir);
        executeConcurrent(deploy, deployDir, "1", List.of(), "deploy");
        deploy.verifyErrorFreeLog();
        List<String> deployedModules = goalsMatching(deploy, Set.of("deploy:deploy")).stream()
                .map(TestGoal::module)
                .toList();
        assertEquals(List.of("reactor-parent", PLUGIN_ARTIFACT, "app"), deployedModules, "explicit deploy must run");
        assertTrue(hasDeployFiles(deployDir), "explicit deploy must write the isolated deployment repository");
        assertTrue(
                Files.isRegularFile(deployDir.resolve("deploy-repo/phase6/reactor/app/1.0/app-1.0.jar")),
                "deploy must write consumer jar to the deployment repository");
        assertTrue(
                Files.isRegularFile(deployDir.resolve(
                        "deploy-repo/phase6/reactor/phase6-maven-plugin/1.0/phase6-maven-plugin-1.0.jar")),
                "deploy must write plugin jar to the deployment repository");
    }

    @Test
    void testMultipleConsumersIndependentModuleLibraryAndMultiplePlugins() throws Exception {
        Path multiDir = freshFixture("multi-consumer", "multi-consumer");
        Verifier multi = newVerifierFor(multiDir);
        executeConcurrent(multi, multiDir, "4", List.of(), "compile", "clean", "compile");
        multi.verifyErrorFreeLog();
        assertNoInstallOrDeploy(multi, multiDir);
        assertNoLocalReactorArtifacts(multi);
        List<TestGoal> multiGoals = relevantGoals(multi);
        assertGoalCountForModule(multiGoals, "phase6:mark", "app1", 2);
        assertGoalCountForModule(multiGoals, "phase6:mark", "app2", 2);
        assertGoalCountForModule(multiGoals, "compiler:compile", "independent", 2);
        assertMarker(multiDir.resolve("app1/target/app1-marker.txt"), "phase6-marker:app1-marker");
        assertMarker(multiDir.resolve("app2/target/app2-marker.txt"), "phase6-marker:app2-marker");
        assertTrue(
                Files.isRegularFile(multiDir.resolve("independent/target/classes/ind/Independent.class")),
                "independent module must compile after clean");

        Path libraryDir = freshFixture("library", "library");
        Verifier library = newVerifierFor(libraryDir);
        executeConcurrent(library, libraryDir, "1", List.of(), "initialize");
        library.verifyErrorFreeLog();
        assertNoInstallOrDeploy(library, libraryDir);
        assertNoLocalReactorArtifacts(library);
        assertTrue(
                Files.isRegularFile(libraryDir.resolve("lib2/target/classes/phase6/lib/Lib2.class")),
                "transitive reactor library dependency must be compiled before the reactor plugin reaches READY");
        assertTrue(
                Files.isRegularFile(libraryDir.resolve("lib/target/classes/phase6/lib/Lib.class")),
                "reactor library dependency must be compiled before the reactor plugin reaches READY");
        assertTrue(
                Files.isRegularFile(libraryDir.resolve("plugin/target/classes/META-INF/maven/plugin.xml")),
                "reactor plugin descriptor must be generated for initialize");

        Path multiPluginDir = freshFixture("multi-plugin", "multi-plugin");
        Verifier multiPlugin = newVerifierFor(multiPluginDir);
        executeConcurrent(multiPlugin, multiPluginDir, "1", List.of(), "package", "clean", "package");
        multiPlugin.verifyErrorFreeLog();
        assertNoInstallOrDeploy(multiPlugin, multiPluginDir);
        assertNoLocalReactorArtifacts(multiPlugin);
        List<TestGoal> multiPluginGoals = relevantGoals(multiPlugin);
        assertGoalCountForModule(multiPluginGoals, "phase6:mark", "app", 2);
        assertGoalCountForModule(multiPluginGoals, "phase6:mark", "phase6-plugin-b", 2);
        assertMarker(multiPluginDir.resolve("app/target/app-marker.txt"), "phase6-marker:app-marker");
        assertMarker(
                multiPluginDir.resolve("plugin-b/target/plugin-b-build-marker.txt"),
                "phase6-marker:plugin-b-build-marker");
    }

    @Test
    void testReactorPluginFailureHandlingDoesNotDeployOrHang() throws Exception {
        Path brokenPluginDir = freshFixture("basic", "failure-plugin");
        Files.writeString(
                brokenPluginDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java"),
                "package phase6.plugin;\npublic class MarkMojo { this is invalid java }\n");
        Verifier brokenPlugin = newVerifierFor(brokenPluginDir);
        runExpectingFailure(brokenPlugin, brokenPluginDir, "1", List.of(), "compile", "clean", "compile");
        assertTrue(logContains(brokenPlugin, "COMPILATION ERROR") || logContains(brokenPlugin, "Compilation failure"));
        assertFalse(hasDeployFiles(brokenPluginDir), "failed plugin build must not deploy");
        assertFalse(Files.exists(brokenPluginDir.resolve("app/target/app-marker.txt")));

        Path brokenLibraryDir = freshFixture("library", "failure-library");
        Files.writeString(
                brokenLibraryDir.resolve("lib/src/main/java/phase6/lib/Lib.java"),
                "package phase6.lib;\npublic class Lib { this is invalid java }\n");
        Verifier brokenLibrary = newVerifierFor(brokenLibraryDir);
        runExpectingFailure(brokenLibrary, brokenLibraryDir, "1", List.of(), "compile", "clean", "compile");
        assertTrue(
                logContains(brokenLibrary, "COMPILATION ERROR") || logContains(brokenLibrary, "Compilation failure"));
        assertFalse(hasDeployFiles(brokenLibraryDir), "failed library/plugin build must not deploy");

        Path brokenTransitiveLibraryDir = freshFixture("library", "failure-transitive-library");
        Files.writeString(
                brokenTransitiveLibraryDir.resolve("lib2/src/main/java/phase6/lib/Lib2.java"),
                "package phase6.lib;\npublic class Lib2 { this is invalid java }\n");
        Verifier brokenTransitiveLibrary = newVerifierFor(brokenTransitiveLibraryDir);
        runExpectingFailure(
                brokenTransitiveLibrary, brokenTransitiveLibraryDir, "1", List.of(), "compile", "clean", "compile");
        assertTrue(logContains(brokenTransitiveLibrary, "COMPILATION ERROR")
                || logContains(brokenTransitiveLibrary, "Compilation failure"));
        assertFalse(hasDeployFiles(brokenTransitiveLibraryDir), "failed transitive library build must not deploy");

        for (String mode : List.of("--fail-fast", "--fail-at-end", "--fail-never")) {
            Path brokenConsumerDir = freshFixture("basic", "failure-consumer-" + mode.substring(2));
            Files.writeString(
                    brokenConsumerDir.resolve("app/src/main/java/demo/App.java"),
                    "package demo;\npublic class App { this is invalid java }\n");
            Verifier brokenConsumer = newVerifierFor(brokenConsumerDir);
            try {
                executeConcurrent(brokenConsumer, brokenConsumerDir, "1", List.of(mode), "compile", "clean", "compile");
            } catch (VerificationException expected) {
                // expected: the consumer module fails compilation
            }
            assertTrue(
                    logContains(brokenConsumer, "COMPILATION ERROR")
                            || logContains(brokenConsumer, "Compilation failure"),
                    mode + ": consumer failure must be reported");
            assertFalse(hasDeployFiles(brokenConsumerDir), mode + ": failed consumer build must not deploy");
            assertFalse(
                    Files.exists(brokenConsumerDir.resolve("deploy-repo")),
                    mode + ": deployment repository must remain unused");
        }

        Path brokenCleanDir = freshFixture("failure-clean", "failure-clean");
        Verifier brokenClean = newVerifierFor(brokenCleanDir);
        runExpectingFailure(brokenClean, brokenCleanDir, "1", List.of(), "compile", "clean", "compile");
        assertTrue(logContains(brokenClean, "injected clean failure"), "clean failure must be reported");
        assertFalse(hasDeployFiles(brokenCleanDir), "failed clean must not deploy");
    }

    @Test
    void testInterruptedReactorPluginBuildTerminatesWithoutDeploying() throws Exception {
        Path testDir = freshFixture("basic", "failure-interrupt");
        Path blocked = testDir.resolve("app/app-blocked.flag");
        Files.writeString(
                testDir.resolve("plugin/src/main/java/phase6/plugin/BlockMojo.java"),
                "package phase6.plugin;\n"
                        + "\n"
                        + "import java.io.File;\n"
                        + "import java.io.IOException;\n"
                        + "import java.nio.file.Files;\n"
                        + "import java.nio.file.Path;\n"
                        + "\n"
                        + "import org.apache.maven.plugin.AbstractMojo;\n"
                        + "import org.apache.maven.plugin.MojoExecutionException;\n"
                        + "import org.apache.maven.plugins.annotations.LifecyclePhase;\n"
                        + "import org.apache.maven.plugins.annotations.Mojo;\n"
                        + "import org.apache.maven.plugins.annotations.Parameter;\n"
                        + "\n"
                        + "@Mojo(name = \"block\", defaultPhase = LifecyclePhase.COMPILE, threadSafe = true)\n"
                        + "public class BlockMojo extends AbstractMojo {\n"
                        + "    @Parameter(required = true)\n"
                        + "    private File blockedFlag;\n"
                        + "\n"
                        + "    @Parameter(required = true)\n"
                        + "    private File releaseFlag;\n"
                        + "\n"
                        + "    @Override\n"
                        + "    public void execute() throws MojoExecutionException {\n"
                        + "        try {\n"
                        + "            Path flag = blockedFlag.toPath();\n"
                        + "            Files.createDirectories(flag.getParent());\n"
                        + "            Files.write(flag, new byte[] {'1'});\n"
                        + "            long deadline = System.nanoTime() + 60_000_000_000L;\n"
                        + "            while (!releaseFlag.isFile() && System.nanoTime() < deadline) {\n"
                        + "                Thread.sleep(100);\n"
                        + "            }\n"
                        + "            if (!releaseFlag.isFile()) {\n"
                        + "                throw new MojoExecutionException(\"blocking goal was not released\");\n"
                        + "            }\n"
                        + "        } catch (IOException e) {\n"
                        + "            throw new MojoExecutionException(\"Failed blocking reactor plugin build\", e);\n"
                        + "        } catch (InterruptedException e) {\n"
                        + "            Thread.currentThread().interrupt();\n"
                        + "            throw new MojoExecutionException(\"Interrupted blocking reactor plugin build\", e);\n"
                        + "        }\n"
                        + "    }\n"
                        + "}\n");
        Path appPom = testDir.resolve("app/pom.xml");
        String pom = Files.readString(appPom);
        String blockingExecution = "        <execution>\n"
                + "          <id>block-compile</id>\n"
                + "          <phase>compile</phase>\n"
                + "          <goals><goal>block</goal></goals>\n"
                + "          <configuration>\n"
                + "            <blockedFlag>${project.basedir}/app-blocked.flag</blockedFlag>\n"
                + "            <releaseFlag>${project.basedir}/app-release.flag</releaseFlag>\n"
                + "          </configuration>\n"
                + "        </execution>\n";
        Files.writeString(appPom, pom.replace("<executions>", "<executions>\n" + blockingExecution));

        Verifier setup = newVerifierFor(testDir);
        Path log = testDir.resolve("interrupt-log.txt");
        boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
        Path mvn = Path.of(System.getProperty("maven.home")).resolve("bin").resolve(windows ? "mvn.cmd" : "mvn");
        String settingsDir = System.getProperty("maven.it.global-settings.dir");
        List<String> command = new ArrayList<>();
        command.add(mvn.toString());
        command.add("-l");
        command.add(log.toString());
        command.add("--errors");
        command.add("--batch-mode");
        command.add("--install-settings");
        command.add(Path.of(settingsDir).resolve("settings-remote.xml").toString());
        command.add("-Daether.remoteRepositoryFilter.groupId=false");
        command.add("-Daether.remoteRepositoryFilter.prefixes=false");
        String tail = System.getProperty("maven.repo.local.tail", "").trim();
        if (!tail.isEmpty()) {
            command.add("-Dmaven.repo.local.tail=" + tail);
        }
        command.add("-Dphase6.deploy.repo=" + testDir.resolve("deploy-repo").toAbsolutePath());
        command.add("-b");
        command.add("concurrent");
        command.add("-T1");
        command.add("compile");
        command.add("clean");
        command.add("compile");
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(testDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().remove("MAVEN_ARGS");
        builder.environment().remove("MAVEN_CONFIG");
        builder.environment()
                .put(
                        "MAVEN_OPTS",
                        "-Duser.home=" + System.getProperty("maven.test.user.home") + " -Dmaven.compiler.release=17");
        Process process = builder.start();
        try {
            long deadline = System.nanoTime() + 30_000_000_000L;
            while (!Files.exists(blocked) && process.isAlive() && System.nanoTime() < deadline) {
                Thread.sleep(100);
            }
            assertTrue(
                    Files.exists(blocked),
                    "build never reached blocking consumer goal; log:\n" + Files.readString(log));
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            assertTrue(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS), "interrupted Maven did not stop");
            assertFalse(process.isAlive(), "interrupted Maven process must be terminated");
            assertFalse(hasDeployFiles(testDir), "interrupted build must not deploy");
            assertNoLocalReactorArtifacts(setup);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void testCleanLifecycleBindingsUseFreshPluginArtifactAcrossPhasesAndRepositories() throws Exception {
        for (String phase : List.of("pre-clean", "clean", "post-clean")) {
            for (boolean seeded : List.of(false, true)) {
                String label = "clean-binding-" + phase + "-" + (seeded ? "seeded" : "fresh");
                Path testDir = freshCleanBindingFixture(label, phase, "fresh");
                Verifier verifier = newVerifierFor(testDir);
                if (seeded) {
                    installStalePlugin("clean-binding-seed-" + phase + "-" + label);
                }
                executeConcurrent(verifier, testDir, "1", List.of(), "compile", "clean", "compile");
                verifier.verifyErrorFreeLog();
                assertNoInstallOrDeploy(verifier, testDir);
                if (!seeded) {
                    assertNoLocalReactorArtifacts(verifier);
                }
                assertEquals(
                        List.of("fresh"),
                        phase6MarkBuilds(verifier),
                        phase + ": clean-lifecycle goal must execute against the fresh post-clean plugin build");
                assertTrue(
                        Files.isRegularFile(testDir.resolve("app/audit-marker/app-marker.txt")),
                        phase + ": marker file must exist");
                assertEquals(
                        "marker=app-marker|build=fresh",
                        Files.readString(testDir.resolve("app/audit-marker/app-marker.txt"))
                                .trim());
                assertTrue(
                        Files.isRegularFile(testDir.resolve("app/released.txt")),
                        phase + ": fresh descriptor parameter must be applied");
                assertTrue(
                        pluginDescriptorsBeforeFirstMark(verifier) >= 2,
                        phase + ": clean goal must run after the post-clean plugin descriptor rebuild");
            }
        }
        for (String threads : List.of("2", "4", "1C")) {
            Path testDir = freshCleanBindingFixture("clean-binding-threads-" + threads, "clean", "fresh");
            Verifier verifier = newVerifierFor(testDir);
            executeConcurrent(verifier, testDir, threads, List.of(), "compile", "clean", "compile");
            verifier.verifyErrorFreeLog();
            assertNoInstallOrDeploy(verifier, testDir);
            assertNoLocalReactorArtifacts(verifier);
            assertEquals(List.of("fresh"), phase6MarkBuilds(verifier), "-T" + threads);
            assertTrue(pluginDescriptorsBeforeFirstMark(verifier) >= 2, "-T" + threads);
            assertTrue(Files.isRegularFile(testDir.resolve("app/released.txt")), "-T" + threads);
        }
    }

    @Test
    void testCleanBindingTrailingConsecutiveExplicitAndRepeatedCommands() throws Exception {
        Map<String, Object[]> cases = Map.of(
                "trailing-clean", new Object[] {List.of("compile", "clean"), 1},
                "trailing-clean-package-clean", new Object[] {List.of("compile", "clean", "package", "clean"), 2},
                "consecutive-cleans", new Object[] {List.of("clean", "clean", "compile"), 2},
                "explicit-clean-then-clean",
                        new Object[] {
                            List.of(
                                    "compile",
                                    "org.apache.maven.plugins:maven-clean-plugin:3.5.0:clean",
                                    "clean"),
                            1
                        },
                "repeated-cleans", new Object[] {List.of("compile", "clean", "compile", "clean", "compile"), 2},
                "leading-clean-package", new Object[] {List.of("clean", "package"), 1});
        for (Map.Entry<String, Object[]> entry : cases.entrySet()) {
            String label = entry.getKey();
            @SuppressWarnings("unchecked")
            List<String> goals = (List<String>) entry.getValue()[0];
            int expectedMarks = (Integer) entry.getValue()[1];
            Path testDir = freshCleanBindingFixture("clean-binding-" + label, "clean", "fresh");
            Verifier verifier = newVerifierFor(testDir);
            executeConcurrent(verifier, testDir, "4", List.of(), goals.toArray(String[]::new));
            verifier.verifyErrorFreeLog();
            assertNoInstallOrDeploy(verifier, testDir);
            assertNoLocalReactorArtifacts(verifier);
            List<String> builds = phase6MarkBuilds(verifier);
            assertEquals(expectedMarks, builds.size(), label + ": unexpected marker count");
            assertTrue(builds.stream().allMatch("fresh"::equals), label + ": markers must all use fresh artifacts");
        }
    }

    @Test
    void testCleanBindingFailureDoesNotUseStaleOrDeploy() throws Exception {
        for (String mode : List.of("--fail-fast", "--fail-at-end", "--fail-never")) {
            Path testDir = freshCleanBindingFixture("clean-binding-failure-" + mode.substring(2), "clean", "fresh");
            addPluginSecondValidateFailure(testDir);
            Verifier verifier = newVerifierFor(testDir);
            if ("--fail-never".equals(mode)) {
                try {
                    executeConcurrent(verifier, testDir, "4", List.of(mode), "compile", "clean", "compile");
                } catch (VerificationException expected) {
                    // fail-never still reports the failed project in the log
                }
            } else {
                runExpectingFailure(verifier, testDir, "4", List.of(mode), "compile", "clean", "compile");
            }
            assertTrue(
                    logContains(verifier, "COMPILATION ERROR") || logContains(verifier, "Compilation failure"),
                    mode + ": plugin generation-2 compilation failure must be reported");
            assertTrue(phase6MarkBuilds(verifier).isEmpty(), mode + ": failing plugin rebuild must block clean goal");
            assertFalse(Files.exists(testDir.resolve("app/audit-marker/app-marker.txt")), mode + ": no marker");
            assertFalse(hasDeployFiles(testDir), mode + ": failure must not deploy");
        }
    }

    @Test
    void testGenerationSpecificResourceAndDescriptorChanges() throws Exception {
        Path resourceDir = freshCleanBindingFixture("clean-binding-generation-resource", "clean", "fresh");
        addGenerationResourceChange(resourceDir);
        Verifier resourceVerifier = newVerifierFor(resourceDir);
        executeConcurrent(
                resourceVerifier,
                resourceDir,
                "1",
                List.of(),
                "compile",
                "clean",
                "compile",
                "clean",
                "compile");
        resourceVerifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(resourceVerifier, resourceDir);
        assertNoLocalReactorArtifacts(resourceVerifier);
        assertEquals(
                List.of("gen2", "gen3"),
                phase6MarkBuilds(resourceVerifier),
                "each clean boundary must use the resource from the matching post-clean plugin rebuild");
        assertEquals(
                "marker=app-marker|build=gen3",
                Files.readString(resourceDir.resolve("app/audit-marker/app-marker.txt"))
                        .trim());

        Path descriptorDir = freshCleanBindingFixture("clean-binding-generation-descriptor", "clean", "fresh");
        addDescriptorChangeOnSecondValidate(descriptorDir);
        Verifier descriptorVerifier = newVerifierFor(descriptorDir);
        executeConcurrent(descriptorVerifier, descriptorDir, "1", List.of(), "compile", "clean", "compile");
        descriptorVerifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(descriptorVerifier, descriptorDir);
        assertNoLocalReactorArtifacts(descriptorVerifier);
        assertEquals(
                List.of("fresh"),
                phase6MarkBuilds(descriptorVerifier),
                "consumer goal must use the rebuilt generation descriptor");
        assertTrue(
                Files.isRegularFile(descriptorDir.resolve("app/released.txt")),
                "descriptor parameter introduced by the fresh plugin rebuild must be applied");
    }

    @Test
    void testCompileBoundReactorPluginClassShapeChangeAcrossCleanBoundaries() throws Exception {
        for (String threads : List.of("1", "2", "4", "1C")) {
            for (boolean seeded : List.of(false, true)) {
                String label = "realm-shape-" + threads + "-" + (seeded ? "seeded" : "fresh");
                Path testDir = freshCleanBindingFixture(label, "compile", "fresh");
                addDescriptorChangeOnSecondValidate(testDir);
                Verifier verifier = newVerifierFor(testDir);
                if (seeded) {
                    installStalePlugin("seed-" + label);
                }
                executeConcurrent(verifier, testDir, threads, List.of(), "compile", "clean", "compile");
                verifier.verifyErrorFreeLog();
                assertNoInstallOrDeploy(verifier, testDir);
                if (!seeded) {
                    assertNoLocalReactorArtifacts(verifier);
                }
                assertEquals(2, phase6MarkBuilds(verifier).size(), label + ": both generations must execute");
                List<RealmObservation> observations = realmObservations(verifier);
                assertEquals(2, observations.size(), label + ": telemetry count");
                assertEquals(
                        List.of(false, true),
                        observations.stream().map(RealmObservation::hasRelease).toList(),
                        label + ": parameter must be absent before clean and present after rebuild");
                assertNotEquals(
                        observations.get(0).loader(),
                        observations.get(1).loader(),
                        label + ": post-clean execution must use a new class realm");
                assertTrue(
                        Files.isRegularFile(testDir.resolve("app/released.txt")),
                        label + ": rebuilt class must receive the new releaseFile parameter");
            }
        }
    }

    @Test
    void testCompileBoundReactorPluginRemovedAndRenamedParameters() throws Exception {
        for (String variant : List.of("removed", "renamed")) {
            for (String threads : List.of("1", "4")) {
                String label = "realm-param-" + variant + "-t" + threads;
                Path testDir = freshCleanBindingFixture(label, "compile", "fresh");
                Path appPom = testDir.resolve("app/pom.xml");
                Files.writeString(
                        appPom,
                        Files.readString(appPom)
                                .replace(
                                        "${project.basedir}/released.txt",
                                        "${project.basedir}/target/old-released.txt"));
                Path mojo = testDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
                String withRelease = Files.readString(mojo);
                String next;
                if ("removed".equals(variant)) {
                    next = stripReleaseParameter(withRelease);
                } else {
                    next = withRelease
                            .replace(
                                    "    @Parameter\n    private File releaseFile;",
                                    "    @Parameter(defaultValue = \"${project.basedir}/renamed.txt\")\n"
                                            + "    private File renamedFile;")
                            .replace("if (releaseFile != null)", "if (renamedFile != null)")
                            .replace("releaseFile.toPath()", "renamedFile.toPath()");
                }
                addMojoSourceReplacementOnSecondValidate(testDir, withRelease, next);
                Verifier verifier = newVerifierFor(testDir);
                executeConcurrent(verifier, testDir, threads, List.of(), "compile", "clean", "compile");
                verifier.verifyErrorFreeLog();
                assertNoInstallOrDeploy(verifier, testDir);
                assertNoLocalReactorArtifacts(verifier);
                assertEquals(2, phase6MarkBuilds(verifier).size(), label + ": both generations must execute");
                List<RealmObservation> observations = realmObservations(verifier);
                assertEquals(2, observations.size(), label + ": telemetry count");
                assertEquals(List.of(true, false), observations.stream().map(RealmObservation::hasRelease).toList());
                assertNotEquals(observations.get(0).loader(), observations.get(1).loader(), label + ": new realm");
                assertFalse(
                        observations.get(1).fields().contains("releaseFile"),
                        label + ": rebuilt class must not expose the removed parameter");
                assertFalse(
                        Files.exists(testDir.resolve("app/target/old-released.txt")),
                        label + ": old release target must have been deleted and not rewritten");
                if ("renamed".equals(variant)) {
                    assertTrue(observations.get(1).fields().contains("renamedFile"), label + ": renamed field");
                    assertTrue(
                            Files.isRegularFile(testDir.resolve("app/renamed.txt")),
                            label + ": renamed parameter default must be applied by the rebuilt class");
                }
            }
        }
    }

    @Test
    void testReactorPluginMethodAndResourceChangesRefreshRealm() throws Exception {
        Path methodDir = freshCleanBindingFixture("realm-method-change", "compile", "fresh");
        Path methodMojo =
                methodDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
        String initialMethod = Files.readString(methodMojo)
                .replace(
                        "        Path directory = outputDirectory.toPath();",
                        "        getLog().info(\"PHASE6_BEHAVIOR label=\" + behavior());\n"
                                + "        Path directory = outputDirectory.toPath();")
                .replace(
                        "    private String loadBuildId() throws MojoExecutionException {",
                        "    private String behavior() {\n        return \"old\";\n    }\n\n"
                                + "    private String loadBuildId() throws MojoExecutionException {");
        String nextMethod = initialMethod.replace("return \"old\";", "return \"new\";");
        addMojoSourceReplacementOnSecondValidate(methodDir, initialMethod, nextMethod);
        Verifier methodVerifier = newVerifierFor(methodDir);
        executeConcurrent(methodVerifier, methodDir, "4", List.of(), "compile", "clean", "compile");
        methodVerifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(methodVerifier, methodDir);
        assertNoLocalReactorArtifacts(methodVerifier);
        assertEquals(List.of("old", "new"), behaviorLabels(methodVerifier));
        List<RealmObservation> methodObservations = realmObservations(methodVerifier);
        assertEquals(2, methodObservations.size());
        assertNotEquals(methodObservations.get(0).loader(), methodObservations.get(1).loader());
        assertTrue(Files.isRegularFile(methodDir.resolve("app/released.txt")));

        Path resourceDir = freshCleanBindingFixture("realm-resource-change", "compile", "fresh");
        String command = "count=0; if [ -f ../realm-resource-count.txt ]; then count=$(cat ../realm-resource-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../realm-resource-count.txt; "
                + "if [ $count -ge 2 ]; then printf 'build.id=gen2\\n' > src/main/resources/phase6-build.properties; fi";
        addPluginAntrun(resourceDir, "realm-resource-change", "validate", command);
        Verifier resourceVerifier = newVerifierFor(resourceDir);
        executeConcurrent(resourceVerifier, resourceDir, "4", List.of(), "compile", "clean", "compile");
        resourceVerifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(resourceVerifier, resourceDir);
        assertNoLocalReactorArtifacts(resourceVerifier);
        assertEquals(List.of("fresh", "gen2"), phase6MarkBuilds(resourceVerifier));
        List<RealmObservation> resourceObservations = realmObservations(resourceVerifier);
        assertEquals(2, resourceObservations.size());
        assertNotEquals(resourceObservations.get(0).loader(), resourceObservations.get(1).loader());
        assertTrue(Files.isRegularFile(resourceDir.resolve("app/released.txt")));
    }

    @Test
    void testUnchangedReactorPluginReusesRealmAcrossRepeatedCleanBoundaries() throws Exception {
        Path testDir = freshCleanBindingFixture("realm-unchanged", "compile", "fresh");
        Verifier verifier = newVerifierFor(testDir);
        executeConcurrent(verifier, testDir, "4", List.of(), "compile", "clean", "compile", "clean", "compile");
        verifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(verifier, testDir);
        assertNoLocalReactorArtifacts(verifier);
        assertEquals(List.of("fresh", "fresh", "fresh"), phase6MarkBuilds(verifier));
        List<RealmObservation> observations = realmObservations(verifier);
        assertEquals(3, observations.size());
        assertEquals(
                1,
                observations.stream().map(RealmObservation::loader).distinct().count(),
                "unchanged reactor plugin artifact must reuse one compatible realm across repeated cleans");
        assertTrue(observations.stream().allMatch(RealmObservation::hasRelease));
        assertTrue(Files.isRegularFile(testDir.resolve("app/released.txt")));
    }

    @Test
    void testMultipleConsumersShareGenerationRealmForRebuiltReactorPlugin() throws Exception {
        for (String threads : List.of("2", "4")) {
            String label = "realm-multi-consumer-t" + threads;
            Path testDir = freshFixture("multi-consumer", label);
            for (String app : List.of("app1", "app2")) {
                Path appPom = testDir.resolve(app + "/pom.xml");
                Files.writeString(
                        appPom,
                        Files.readString(appPom)
                                .replace(
                                        "<configuration><markerName>"
                                                + app
                                                + "-marker</markerName></configuration>",
                                        "<configuration><markerName>"
                                                + app
                                                + "-marker</markerName><releaseFile>${project.basedir}/released.txt</releaseFile></configuration>"));
            }
            Path mojo = testDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
            String initial = addRealmTelemetry(Files.readString(mojo));
            String next = addReleaseParameterAndWrite(initial);
            addMojoSourceReplacementOnSecondValidate(testDir, initial, next);
            Verifier verifier = newVerifierFor(testDir);
            executeConcurrent(verifier, testDir, threads, List.of(), "compile", "clean", "compile");
            verifier.verifyErrorFreeLog();
            assertNoInstallOrDeploy(verifier, testDir);
            assertNoLocalReactorArtifacts(verifier);
            List<RealmObservation> observations = realmObservations(verifier);
            assertEquals(4, observations.size(), label + ": two consumers times two generations");
            List<RealmObservation> old = observations.stream()
                    .filter(observation -> !observation.hasRelease())
                    .toList();
            List<RealmObservation> refreshed = observations.stream()
                    .filter(RealmObservation::hasRelease)
                    .toList();
            assertEquals(2, old.size(), label + ": pre-clean executions");
            assertEquals(2, refreshed.size(), label + ": post-clean executions");
            assertEquals(1, old.stream().map(RealmObservation::loader).distinct().count(), label + ": shared old realm");
            assertEquals(
                    1,
                    refreshed.stream().map(RealmObservation::loader).distinct().count(),
                    label + ": shared refreshed realm");
            assertNotEquals(old.get(0).loader(), refreshed.get(0).loader(), label + ": new generation realm");
            assertTrue(Files.isRegularFile(testDir.resolve("app1/released.txt")));
            assertTrue(Files.isRegularFile(testDir.resolve("app2/released.txt")));
        }
    }

    @Test
    void testReactorPluginTransitiveDependencyChangeLoadsNewImplementation() throws Exception {
        Path testDir = freshFixture("library", "realm-transitive-dependency");
        Path lib2Source = testDir.resolve("lib2/src/main/java/phase6/lib/Lib2.java");
        String initialLib2 = Files.readString(lib2Source).replace("return \"base-ok\";", "return \"base0\";");
        String nextLib2 = initialLib2.replace("return \"base0\";", "return \"base2\";");
        Files.writeString(lib2Source, initialLib2);
        Files.writeString(testDir.resolve("lib2/Lib2-next.java"), nextLib2);
        String command = "count=0; if [ -f ../realm-dep-count.txt ]; then count=$(cat ../realm-dep-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../realm-dep-count.txt; "
                + "if [ $count -ge 2 ]; then cp Lib2-next.java src/main/java/phase6/lib/Lib2.java; fi";
        addAntrunPlugin(testDir.resolve("lib2/pom.xml"), "realm-dependency-change", "validate", command);

        Path mojo = testDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
        String source = Files.readString(mojo)
                .replace(
                        "        if (!lib.message().startsWith(\"lib-\")) {\n"
                                + "            throw new MojoExecutionException(\"bad lib\");\n"
                                + "        }\n",
                        "")
                .replace(
                        "        Path directory = outputDirectory.toPath();",
                        "        ClassLoader realmLoader = MarkMojo.class.getClassLoader();\n"
                                + "        getLog().info(\"PHASE6_REALM loader=\" + System.identityHashCode(realmLoader)\n"
                                + "                + \" hasRelease=false fields=[]\");\n"
                                + "        getLog().info(\"PHASE6_LIB \" + lib.message());\n"
                                + "        Path directory = outputDirectory.toPath();");
        Files.writeString(mojo, source);
        Verifier verifier = newVerifierFor(testDir);
        executeConcurrent(verifier, testDir, "4", List.of(), "compile", "clean", "compile");
        verifier.verifyErrorFreeLog();
        assertNoInstallOrDeploy(verifier, testDir);
        assertNoLocalReactorArtifacts(verifier);
        assertEquals(List.of("base0-lib-ok", "base2-lib-ok"), libraryMessages(verifier));
        List<RealmObservation> observations = realmObservations(verifier);
        assertEquals(2, observations.size());
        assertNotEquals(observations.get(0).loader(), observations.get(1).loader());
    }

    @Test
    void testPackageCleanPackageRebuildsPluginRealmAndResources() throws Exception {
        for (boolean seeded : List.of(false, true)) {
            String label = "realm-package-" + (seeded ? "seeded" : "fresh");
            Path testDir = freshCleanBindingFixture(label, "compile", "fresh");
            addRealmShapeChangeWithResourceOnSecondValidate(testDir);
            Verifier verifier = newVerifierFor(testDir);
            if (seeded) {
                installStalePlugin("seed-" + label);
            }
            executeConcurrent(verifier, testDir, "4", List.of(), "package", "clean", "package");
            verifier.verifyErrorFreeLog();
            assertNoInstallOrDeploy(verifier, testDir);
            if (!seeded) {
                assertNoLocalReactorArtifacts(verifier);
            }
            assertEquals(List.of("fresh", "gen2"), phase6MarkBuilds(verifier));
            List<RealmObservation> observations = realmObservations(verifier);
            assertEquals(2, observations.size());
            assertEquals(List.of(false, true), observations.stream().map(RealmObservation::hasRelease).toList());
            assertNotEquals(observations.get(0).loader(), observations.get(1).loader());
            assertTrue(Files.isRegularFile(testDir.resolve("app/released.txt")));
        }
    }

    @Test
    void testCompileBoundPluginRebuildFailureDoesNotUseStaleOrDeploy() throws Exception {
        Path testDir = freshCleanBindingFixture("realm-rebuild-failure", "compile", "fresh");
        addPluginSecondValidateFailure(testDir);
        Verifier verifier = newVerifierFor(testDir);
        runExpectingFailure(verifier, testDir, "4", List.of(), "compile", "clean", "compile");
        assertTrue(logContains(verifier, "COMPILATION ERROR") || logContains(verifier, "Compilation failure"));
        assertEquals(1, phase6MarkBuilds(verifier).size(), "only the pre-clean execution may complete");
        assertEquals(1, realmObservations(verifier).size());
        assertFalse(hasDeployFiles(testDir));
    }

    private record CommandCase(String label, List<String> goals, Map<String, Integer> expectedCounts) {}

    private record TestGoal(String module, String goal, int index) {
        String key() {
            return goal;
        }
    }

    private record RealmObservation(
            String marker, int loader, boolean hasRelease, List<String> fields) {}

    private Path freshFixture(String resource, String name) throws IOException {
        Path source = extractResources(RESOURCES + "/" + resource);
        Path target = source.resolveSibling(resource + "-" + name);
        if (Files.exists(target)) {
            try (Stream<Path> walk = Files.walk(target)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.delete(path);
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                });
            }
        }
        copyDirectory(source, target);
        Files.createDirectories(target.resolve(".mvn"));
        return target;
    }

    private Verifier newVerifierFor(Path testDir) throws VerificationException, IOException {
        Verifier verifier = newVerifier(testDir);
        verifier.setAutoclean(false);
        verifier.deleteArtifacts(GROUP);
        return verifier;
    }

    private Path freshCleanBindingFixture(String name, String bindingPhase, String buildId) throws IOException {
        Path source = extractResources(RESOURCES + "/clean-binding");
        Path target = source.resolveSibling("clean-binding-" + name);
        deleteRecursively(target);
        copyDirectory(source, target);
        Files.createDirectories(target.resolve(".mvn"));
        if (!"clean".equals(bindingPhase)) {
            Path appPom = target.resolve("app/pom.xml");
            String pom = Files.readString(appPom);
            Files.writeString(appPom, pom.replace("<phase>clean</phase>", "<phase>" + bindingPhase + "</phase>"));
        }
        if (!"fresh".equals(buildId)) {
            Path properties = target.resolve("plugin/src/main/resources/phase6-build.properties");
            Files.writeString(
                    properties, Files.readString(properties).replace("build.id=fresh", "build.id=" + buildId));
        }
        return target;
    }

    private void installStalePlugin(String label) throws Exception {
        Path seedDir = freshCleanBindingFixture(label, "clean", "stale");
        stripReleaseParameter(seedDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java"));
        Verifier seed = newVerifier(seedDir);
        seed.setAutoclean(false);
        seed.setLogFileName("seed-install.log");
        seed.addCliArguments(
                "-B",
                "-ntp",
                "-Dphase6.deploy.repo=" + seedDir.resolve("deploy-repo"),
                "-pl",
                "plugin",
                "-am",
                "install");
        seed.execute();
        seed.verifyErrorFreeLog();
    }

    private void stripReleaseParameter(Path mojo) throws IOException {
        Files.writeString(mojo, stripReleaseParameter(Files.readString(mojo)));
    }

    private static String stripReleaseParameter(String source) {
        source = source.replace("    @Parameter\n    private File releaseFile;\n\n", "");
        String guard = "            if (releaseFile != null) {\n"
                + "                Files.createDirectories(releaseFile.toPath().toAbsolutePath().getParent());\n"
                + "                Files.write(releaseFile.toPath(), \"released\\n\".getBytes(StandardCharsets.UTF_8));\n"
                + "            }\n";
        return source.replace(guard, "");
    }

    private void addMojoSourceReplacementOnSecondValidate(Path testDir, String initial, String next)
            throws IOException {
        Path mojo = testDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
        Files.writeString(mojo, initial);
        Files.writeString(testDir.resolve("MarkMojo-next.java"), next);
        String command = "count=0; if [ -f ../realm-source-count.txt ]; then count=$(cat ../realm-source-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../realm-source-count.txt; "
                + "if [ $count -ge 2 ]; then cp ../MarkMojo-next.java src/main/java/phase6/plugin/MarkMojo.java; fi";
        addPluginAntrun(testDir, "realm-source-change", "validate", command);
    }

    private static String addRealmTelemetry(String source) {
        return source.replace(
                "    @Override\n    public void execute() throws MojoExecutionException {\n",
                "    @Override\n    public void execute() throws MojoExecutionException {\n"
                        + "        ClassLoader realmLoader = MarkMojo.class.getClassLoader();\n"
                        + "        getLog().info(\"PHASE6_REALM marker=\" + markerName + \" loader=\"\n"
                        + "                + System.identityHashCode(realmLoader)\n"
                        + "                + \" hasRelease=\" + java.util.Arrays.stream(MarkMojo.class.getDeclaredFields())\n"
                        + "                        .anyMatch(field -> field.getName().equals(\"releaseFile\"))\n"
                        + "                + \" fields=\" + java.util.Arrays.stream(MarkMojo.class.getDeclaredFields())\n"
                        + "                        .map(java.lang.reflect.Field::getName)\n"
                        + "                        .sorted()\n"
                        + "                        .toList());\n");
    }

    private static String addReleaseParameterAndWrite(String source) {
        source = source.replace(
                "    @Parameter(defaultValue = \"phase6-marker\")\n    private String markerName;\n",
                "    @Parameter(defaultValue = \"phase6-marker\")\n    private String markerName;\n\n"
                        + "    @Parameter\n    private File releaseFile;\n");
        String write = "            getLog().info(\"PHASE6_MARK \" + markerName + \" -> \" + marker);\n";
        return source.replace(
                write,
                write
                        + "            if (releaseFile != null) {\n"
                        + "                Files.createDirectories(releaseFile.toPath().toAbsolutePath().getParent());\n"
                        + "                Files.write(releaseFile.toPath(), \"released\\n\".getBytes(StandardCharsets.UTF_8));\n"
                        + "            }\n");
    }

    private void addGenerationResourceChange(Path testDir) throws IOException {
        String command = "count=0; if [ -f ../gen-resource-count.txt ]; then count=$(cat ../gen-resource-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../gen-resource-count.txt; "
                + "printf 'build.id=gen%s\\n' $count > src/main/resources/phase6-build.properties";
        addPluginAntrun(testDir, "gen-resource-change", "validate", command);
    }

    private void addDescriptorChangeOnSecondValidate(Path testDir) throws IOException {
        Path mojo = testDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
        String withRelease = Files.readString(mojo);
        Files.writeString(testDir.resolve("MarkMojo-with-release.java"), withRelease);
        stripReleaseParameter(mojo);
        String command = "count=0; if [ -f ../gen-descriptor-count.txt ]; then count=$(cat ../gen-descriptor-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../gen-descriptor-count.txt; "
                + "if [ $count -ge 2 ]; then cp ../MarkMojo-with-release.java "
                + "src/main/java/phase6/plugin/MarkMojo.java; fi";
        addPluginAntrun(testDir, "gen-descriptor-change", "validate", command);
    }

    private void addRealmShapeChangeWithResourceOnSecondValidate(Path testDir) throws IOException {
        Path mojo = testDir.resolve("plugin/src/main/java/phase6/plugin/MarkMojo.java");
        String withRelease = Files.readString(mojo);
        Files.writeString(testDir.resolve("MarkMojo-with-release.java"), withRelease);
        stripReleaseParameter(mojo);
        String command = "count=0; if [ -f ../realm-package-count.txt ]; then count=$(cat ../realm-package-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../realm-package-count.txt; "
                + "if [ $count -ge 2 ]; then cp ../MarkMojo-with-release.java "
                + "src/main/java/phase6/plugin/MarkMojo.java; "
                + "printf 'build.id=gen2\\n' > src/main/resources/phase6-build.properties; fi";
        addPluginAntrun(testDir, "realm-package-change", "validate", command);
    }

    private void addPluginSecondValidateFailure(Path testDir) throws IOException {
        String command = "count=0; if [ -f ../gen2-failure-count.txt ]; then count=$(cat ../gen2-failure-count.txt); fi; "
                + "count=$((count+1)); echo $count > ../gen2-failure-count.txt; "
                + "if [ $count -ge 2 ]; then echo 'package phase6.plugin; public class MarkMojo { this is invalid java }' "
                + "> src/main/java/phase6/plugin/MarkMojo.java; fi";
        addPluginAntrun(testDir, "gen2-failure", "validate", command);
    }

    private void addPluginAntrun(Path testDir, String id, String phase, String command) throws IOException {
        addAntrunPlugin(testDir.resolve("plugin/pom.xml"), id, phase, command);
    }

    private void addAntrunPlugin(Path pomPath, String id, String phase, String command) throws IOException {
        String block = "      <plugin>\n"
                + "        <groupId>org.apache.maven.plugins</groupId>\n"
                + "        <artifactId>maven-antrun-plugin</artifactId>\n"
                + "        <version>3.2.0</version>\n"
                + "        <executions>\n"
                + "          <execution>\n"
                + "            <id>"
                + id
                + "</id>\n"
                + "            <phase>"
                + phase
                + "</phase>\n"
                + "            <goals><goal>run</goal></goals>\n"
                + "            <configuration><target><exec executable=\"/bin/sh\">\n"
                + "              <arg value=\"-c\"/>\n"
                + "              <arg value=\""
                + xmlEscape(command)
                + "\"/>\n"
                + "            </exec></target></configuration>\n"
                + "          </execution>\n"
                + "        </executions>\n"
                + "      </plugin>\n";
        String pom = Files.readString(pomPath);
        String pluginsEnd = "    </plugins>\n  </build>";
        if (pom.contains(pluginsEnd)) {
            Files.writeString(pomPath, pom.replace(pluginsEnd, block + pluginsEnd));
        } else if (pom.contains("</plugins>")) {
            int pluginsClose = pom.lastIndexOf("</plugins>");
            int lineStart = pom.lastIndexOf('\n', pluginsClose) + 1;
            Files.writeString(pomPath, pom.substring(0, lineStart) + block + pom.substring(lineStart));
        } else {
            String build = "  <build>\n    <plugins>\n" + block + "    </plugins>\n  </build>\n";
            int projectEnd = pom.lastIndexOf("</project>");
            Files.writeString(pomPath, pom.substring(0, projectEnd) + build + pom.substring(projectEnd));
        }
    }

    private static String xmlEscape(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private List<String> phase6MarkBuilds(Verifier verifier) throws IOException {
        Pattern pattern = Pattern.compile("PHASE6_MARK (.+?) build=(\\S+)");
        List<String> builds = new ArrayList<>();
        for (String line : verifier.loadLogLines()) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find() && line.contains("[INFO] PHASE6_MARK")) {
                builds.add(matcher.group(2));
            }
        }
        return builds;
    }

    private List<RealmObservation> realmObservations(Verifier verifier) throws IOException {
        Pattern pattern = Pattern.compile(
                "PHASE6_REALM (?:marker=(\\S+) )?loader=(\\d+) hasRelease=(true|false) fields=\\[([^\\]]*)\\]");
        List<RealmObservation> observations = new ArrayList<>();
        for (String line : verifier.loadLogLines()) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                List<String> fields = matcher.group(4).isBlank()
                        ? List.of()
                        : List.of(matcher.group(4).split(", "));
                observations.add(new RealmObservation(
                        matcher.group(1), Integer.parseInt(matcher.group(2)), Boolean.parseBoolean(matcher.group(3)), fields));
            }
        }
        return observations;
    }

    private List<String> behaviorLabels(Verifier verifier) throws IOException {
        Pattern pattern = Pattern.compile("PHASE6_BEHAVIOR label=(\\S+)");
        List<String> labels = new ArrayList<>();
        for (String line : verifier.loadLogLines()) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                labels.add(matcher.group(1));
            }
        }
        return labels;
    }

    private List<String> libraryMessages(Verifier verifier) throws IOException {
        Pattern pattern = Pattern.compile("PHASE6_LIB (\\S+)");
        List<String> messages = new ArrayList<>();
        for (String line : verifier.loadLogLines()) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                messages.add(matcher.group(1));
            }
        }
        return messages;
    }

    private int pluginDescriptorsBeforeFirstMark(Verifier verifier) throws IOException {
        List<String> lines = verifier.loadLogLines();
        int firstMark = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("PHASE6_MARK ")) {
                firstMark = i;
                break;
            }
        }
        int descriptors = 0;
        for (int i = 0; i < firstMark; i++) {
            Matcher matcher = HEADER.matcher(lines.get(i));
            if (matcher.find()
                    && "plugin".equals(matcher.group(1))
                    && "descriptor".equals(matcher.group(2))
                    && "phase6-maven-plugin".equals(matcher.group(3))) {
                descriptors++;
            }
        }
        return descriptors;
    }

    private static void deleteRecursively(Path target) throws IOException {
        if (!Files.exists(target)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(target)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private void executeConcurrent(Verifier verifier, Path testDir, String threads, List<String> modes, String... goals)
            throws VerificationException {
        List<String> args = new ArrayList<>();
        args.add("-b");
        args.add("concurrent");
        args.add("-T" + threads);
        args.addAll(modes);
        args.add("-Dphase6.deploy.repo=" + testDir.resolve("deploy-repo").toAbsolutePath());
        args.addAll(List.of(goals));
        verifier.addCliArguments(args.toArray(String[]::new));
        verifier.execute();
    }

    private void runExpectingFailure(
            Verifier verifier, Path testDir, String threads, List<String> modes, String... goals) throws Exception {
        try {
            executeConcurrent(verifier, testDir, threads, modes, goals);
            fail("Expected build failure but build succeeded");
        } catch (VerificationException expected) {
            // expected
        }
    }

    private void assertNoInstallOrDeploy(Verifier verifier, Path testDir) throws Exception {
        List<TestGoal> goals = relevantGoals(verifier);
        assertTrue(
                goals.stream().noneMatch(g -> g.goal().equals("install:install")),
                "unrequested install goal executed: " + goals);
        assertTrue(
                goals.stream().noneMatch(g -> g.goal().equals("deploy:deploy")),
                "unrequested deploy goal executed: " + goals);
        assertFalse(hasDeployFiles(testDir), "deployment repository unexpectedly contains files");
    }

    private void assertNoLocalReactorArtifacts(Verifier verifier) throws IOException {
        Path groupDir = verifier.getLocalRepository().resolve("phase6/reactor");
        if (Files.exists(groupDir)) {
            try (Stream<Path> walk = Files.walk(groupDir)) {
                List<Path> jars = walk.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".jar"))
                        .toList();
                assertTrue(jars.isEmpty(), "unrequested reactor artifacts were installed: " + jars);
            }
        }
    }

    private void assertMarker(Path marker, String expectedContent) throws IOException {
        assertTrue(Files.isRegularFile(marker), "expected generated marker at " + marker);
        assertEquals(expectedContent, Files.readString(marker).trim());
    }

    private boolean hasDeployFiles(Path testDir) throws IOException {
        Path deploy = testDir.resolve("deploy-repo");
        if (!Files.exists(deploy)) {
            return false;
        }
        try (Stream<Path> walk = Files.walk(deploy)) {
            return walk.anyMatch(Files::isRegularFile);
        }
    }

    private boolean logContains(Verifier verifier, String text) throws IOException {
        return verifier.loadLogLines().stream().anyMatch(line -> line.contains(text));
    }

    private List<TestGoal> relevantGoals(Verifier verifier) throws IOException {
        return goalsMatching(
                verifier,
                Set.of(
                        "phase6:mark",
                        "clean:clean",
                        "compiler:compile",
                        "plugin:descriptor",
                        "install:install",
                        "deploy:deploy",
                        "surefire:test",
                        "jar:jar"));
    }

    private List<TestGoal> goalsMatching(Verifier verifier, Set<String> wanted) throws IOException {
        List<TestGoal> result = new ArrayList<>();
        List<String> lines = verifier.loadLogLines();
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = HEADER.matcher(lines.get(i));
            if (m.find()) {
                String goal = m.group(1) + ":" + m.group(2);
                if (wanted.contains(goal)) {
                    result.add(new TestGoal(m.group(3), goal, i));
                }
            }
        }
        return result;
    }

    private int indexOfLogLine(Verifier verifier, int markLineIndex) throws IOException {
        return markLineIndex;
    }

    private void assertGoalCount(List<TestGoal> goals, String goal, int expected, String label) {
        long actual = goals.stream().filter(g -> g.goal().equals(goal)).count();
        assertEquals(
                expected,
                actual,
                label + ": unexpected count for " + goal + " in "
                        + goals.stream().map(g -> g.module() + ":" + g.goal()).toList());
    }

    private void assertGoalCountForModule(List<TestGoal> goals, String goal, String module, int expected) {
        long actual = goals.stream()
                .filter(g -> g.goal().equals(goal) && g.module().equals(module))
                .count();
        assertEquals(expected, actual, "unexpected count for " + module + ":" + goal);
    }

    private static String slug(String label) {
        return label.replace(' ', '-');
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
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
    }
}
