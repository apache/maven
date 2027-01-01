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
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenITmng13763ConcurrentAggregatorOrderingTest extends AbstractMavenIntegrationTestCase {
    private static final String GROUP = "org.apache.maven.its.mng13763";
    private static final String VERSION = "1.0-SNAPSHOT";
    private static final String PROBE = "aggregator-ordering-probe-maven-plugin";

    @Test
    void testSiblingParentDoesNotReplaceChildAggregator() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("siblings");
        project(root, "", "<artifactId>root</artifactId><modules><module>parent</module><module>child</module></modules>");
        project(root.resolve("parent"), "", "<artifactId>parent</artifactId>" + plugin(VERSION, "", execution("aggregate", "package", "aggregate", "")));
        project(root.resolve("child"), parent("parent", "../parent/pom.xml"), "<artifactId>child</artifactId>");
        build(root, "package").execute();
        assertTrue(Files.exists(root.resolve("child/target/aggregate-observed.txt")));
    }

    @Test
    void testExecutionInheritanceOverridesPlugin() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("override");
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", "package", "aggregate", "<inherited>true</inherited>")));
        project(root.resolve("a"), parent("root", "../pom.xml"), "<artifactId>a</artifactId>" + plugin(VERSION, "", ""));
        build(root, "package").execute();
        assertTrue(Files.exists(root.resolve("target/aggregate-observed.txt")));
        assertFalse(Files.exists(root.resolve("a/target/aggregate-observed.txt")));
    }

    @Test
    void testInheritedRootHooksRunOnce() throws Exception {
        assertEquals(
                List.of("start:root", "contribute", "contribute", "finish:root"),
                runInheritanceBuild("inheritance-on", false));
    }

    @Test
    void testExplicitChildHooksStillRun() throws Exception {
        List<String> executions = runInheritanceBuild("explicit-child-hooks", true);
        assertEquals(
                List.of("start:root", "start:a", "finish:a", "finish:root"),
                executions.stream().filter(event -> !event.equals("contribute")).toList());
    }

    @Test
    void testPartialBuildWithRootRunsHooksAroundSelectedChild() throws Exception {
        Path root = runPartialReactor(".,a,!b", List.of("start:root", "contribute", "finish:root"));
        assertEquals("a=true b=false aa=false", Files.readString(root.resolve("target/aggregate-observed.txt")));
    }

    @Test
    void testPartialBuildWithoutRootRunsOnlySelectedChild() throws Exception {
        Path root = runPartialReactor("a", List.of("contribute"));
        assertFalse(Files.exists(root.resolve("target/aggregate-observed.txt")));
    }

    @Test
    void testConcurrentReactorHooksCollectTheSelectedChild() throws Exception {
        verifyReactorHooksCollectTheSelectedChild("concurrent", "a");
    }

    @Test
    void testMultithreadedReactorHooksCollectTheSelectedChild() throws Exception {
        verifyReactorHooksCollectTheSelectedChild("multithreaded", "a");
    }

    @Test
    void testDefaultBuilderReactorHooksCollectTheSelectedChild() throws Exception {
        verifyReactorHooksCollectTheSelectedChild("singlethreaded", "a");
    }

    @Test
    void testReactorHooksRunOnceWithTheRootSelected() throws Exception {
        for (String builder : List.of("concurrent", "multithreaded", "singlethreaded")) {
            verifyReactorHooksCollectTheSelectedChild(builder, ".,a,!b");
        }
    }

    @Test
    void testMultithreadedReactorHooksWaitForBothSelectedChildren() throws Exception {
        Path root = createPartialReactor(reactorHooks());
        Verifier verifier = partialBuild(root, "multithreaded", "a,b");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(List.of("start:root", "contribute", "contribute", "finish:root"), probeExecutions(verifier));
        assertArchive(root, List.of("a", "b"));
    }

    @Test
    void testFailedSelectedChildSkipsTheReactorArchive() throws Exception {
        for (String builder : List.of("concurrent", "multithreaded", "singlethreaded")) {
            Path root = createPartialReactor(reactorHooks());
            Verifier verifier = partialBuild(root, builder, "a");
            verifier.addCliArguments("--fail-at-end", "-DfailModule=a");
            assertThrows(VerificationException.class, verifier::execute);
            verifier.verifyTextInLog("Intentional failure in a");

            assertEquals(List.of("start:root", "contribute"), probeExecutions(verifier));
            assertFalse(Files.exists(root.resolve("target/contributions.zip")));
        }
    }

    private void verifyReactorHooksCollectTheSelectedChild(String builder, String projects) throws Exception {
        Path root = createPartialReactor(reactorHooks());
        Verifier verifier = partialBuild(root, builder, projects);
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(List.of("start:root", "contribute", "finish:root"), probeExecutions(verifier));
        assertArchive(root, List.of("a"));
    }

    private Path runPartialReactor(String projects, List<String> expectedExecutions) throws Exception {
        Path root = createPartialReactor(execution("start", "before:all", "aggregate", "")
                + execution("finish", "after:all", "aggregate", ""));
        Verifier verifier = partialBuild(root, "concurrent", projects);
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals("a", Files.readString(root.resolve("a/target/touched.txt")));
        assertFalse(Files.exists(root.resolve("b/target/touched.txt")));
        assertEquals(expectedExecutions, probeExecutions(verifier));
        return root;
    }

    private Path createPartialReactor(String hooks) throws Exception {
        Path root = preparePlugin().resolve("partial-reactor");
        project(
                root,
                "",
                "<artifactId>root</artifactId><modules><module>a</module><module>b</module></modules>"
                        + plugin(VERSION, "<inherited>false</inherited>", hooks));
        for (String child : List.of("a", "b")) {
            project(
                    root.resolve(child),
                    parent("root", "../pom.xml"),
                    "<artifactId>" + child + "</artifactId>"
                            + plugin(VERSION, "", execution("contribute", "package", "touch", "")));
        }

        return root;
    }

    private Verifier partialBuild(Path root, String builder, String projects) throws Exception {
        Verifier verifier = newVerifier(root);
        if (!"singlethreaded".equals(builder)) {
            verifier.addCliArguments("--builder", builder, "-T2");
        }
        verifier.addCliArguments("--projects=" + projects, "package");
        return verifier;
    }

    private String reactorHooks() {
        return execution("start", "before:reactor", "aggregate", "")
                + execution("finish", "after:reactor", "archive", "");
    }

    private void assertArchive(Path root, List<String> projects) throws IOException {
        try (ZipFile zip = new ZipFile(root.resolve("target/contributions.zip").toFile())) {
            assertEquals(
                    projects.stream().map(project -> project + "/touched.txt").toList(),
                    zip.stream().map(entry -> entry.getName()).sorted().toList());
            for (String project : projects) {
                try (var input = zip.getInputStream(zip.getEntry(project + "/touched.txt"))) {
                    assertEquals(project, new String(input.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    private List<String> runInheritanceBuild(String fixture, boolean declareChildHooks) throws Exception {
        Path root = preparePlugin().resolve(fixture);
        String hooks = execution("start", "before:all", "aggregate", "")
                + execution("finish", "after:all", "aggregate", "");
        project(
                root,
                "",
                "<artifactId>root</artifactId><modules><module>a</module><module>b</module></modules>"
                        + plugin(VERSION, "<inherited>true</inherited>", hooks));
        for (String child : List.of("a", "b")) {
            String executions = execution("contribute", "package", "touch", "");
            if (declareChildHooks && child.equals("a")) {
                executions += hooks;
            }
            project(
                    root.resolve(child),
                    parent("root", "../pom.xml"),
                    "<artifactId>" + child + "</artifactId>" + plugin(VERSION, "", executions));
        }

        Verifier verifier = build(root, "package");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals("a", Files.readString(root.resolve("a/target/touched.txt")));
        assertEquals("b", Files.readString(root.resolve("b/target/touched.txt")));
        return probeExecutions(verifier);
    }

    private List<String> probeExecutions(Verifier verifier) throws IOException {
        Pattern executionHeader = Pattern.compile(":(?:aggregate|archive|touch) \\((start|contribute|finish)\\) @ (\\S+) ---$");
        return verifier.loadLogLines().stream()
                .map(executionHeader::matcher)
                .filter(Matcher::find)
                .map(match -> match.group(1).equals("contribute") ? "contribute" : match.group(1) + ":" + match.group(2))
                .toList();
    }

    @Test
    void testPluginVersionChangesAggregatorFlag() throws Exception {
        verifyPluginVersion(false);
    }

    @Test
    void testPluginVersionChangesDefaultPhase() throws Exception {
        verifyPluginVersion(true);
    }

    private void verifyPluginVersion(boolean defaultPhase) throws Exception {
        Path dir = extractPlugin();
        Path pom = dir.resolve("plugin/pom.xml");
        Path source = dir.resolve("plugin/src/main/java/org/apache/maven/its/mng13763/AggregateMojo.java");
        String originalPom = Files.readString(pom);
        String originalSource = Files.readString(source);
        Files.writeString(pom, originalPom.replace("<version>1.0-SNAPSHOT</version>", "<version>0.9-SNAPSHOT</version>"));
        Files.writeString(source, defaultPhase
                ? originalSource.replace("LifecyclePhase.PACKAGE", "LifecyclePhase.COMPILE")
                : originalSource.replace("aggregator = true", "aggregator = false"));
        try {
            installPlugin(dir);
        } finally {
            Files.writeString(pom, originalPom);
            Files.writeString(source, originalSource);
        }
        installPlugin(dir);
        Path root = dir.resolve(defaultPhase ? "default-phase" : "versions");
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module></modules>"
                + plugin("0.9-SNAPSHOT", "", execution("aggregate", defaultPhase ? null : "package", "aggregate", "")));
        project(root.resolve("a"), parent("root", "../pom.xml"), "<artifactId>a</artifactId>" + plugin(VERSION, "", ""));
        build(root, "package").execute();
        assertTrue(Files.exists(root.resolve("a/target/aggregate-observed.txt")));
    }

    @Test
    void testPreparePackageAggregatorWaitsForChildren() throws Exception {
        verifyAlias("prepare-package");
    }

    @Test
    void testProcessClassesAggregatorWaitsForChildren() throws Exception {
        verifyAlias("process-classes");
    }

    private void verifyAlias(String phase) throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("alias-" + phase);
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", phase, "aggregate", ""))
                        .replace("<executions>", "<configuration><expectedAggregates><expectedAggregate>a/target/touched.txt</expectedAggregate></expectedAggregates></configuration><executions>"));
        project(root.resolve("a"), parent("root", "../pom.xml"), "<artifactId>a</artifactId>"
                + plugin(VERSION, "", execution("touch", phase, "touch", "")));
        Verifier verifier = build(root, "package");
        verifier.execute();
        verifier.verifyErrorFreeLog();
        assertTrue(Files.exists(root.resolve("target/aggregate-observed.txt")));
    }

    @Test
    void testSamePhaseConsumerRunsAfterAggregator() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("sequence");
        project(root, "", "<artifactId>root</artifactId>" + plugin(VERSION, "", execution("ordered", "package", "aggregate</goal><goal>check", "")));
        Verifier verifier = build(root, "package");
        verifier.execute();
        verifier.verifyErrorFreeLog();
    }

    @Test
    void testVerifyAggregatorDoesNotRunAfterNestedTestFailure() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("failure");
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module><module>b</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", "verify", "aggregate", "")));
        for (String child : new String[] {"a", "b"}) {
            project(root.resolve(child), parent("root", "../pom.xml"), "<artifactId>" + child + "</artifactId>"
                    + plugin(VERSION, "", execution("touch", "test", "touch", "")));
        }
        Verifier verifier = build(root, "verify");
        verifier.addCliArgument("--fail-at-end");
        verifier.addCliArgument("-DfailModule=a");
        assertThrows(VerificationException.class, verifier::execute);
        assertFalse(Files.exists(root.resolve("target/aggregate-observed.txt")));
        assertTrue(Files.exists(root.resolve("b/target/touched.txt")));
    }

    @Test
    void directAggregatorReadsCurrentPackageOutput() throws Exception {
        Path root = preparePlugin().resolve("direct-package");
        String configuration = "<configuration><attachArtifact>true</attachArtifact>"
                + "<archiveContributions>true</archiveContributions><expectedAggregates>"
                + "<expectedAggregate>a/target/touched.txt</expectedAggregate>"
                + "<expectedAggregate>b/target/touched.txt</expectedAggregate>"
                + "</expectedAggregates></configuration>";
        project(
                root,
                "",
                "<artifactId>root</artifactId><modules><module>a</module><module>b</module></modules>"
                        + plugin(VERSION, "<inherited>false</inherited>" + configuration, ""));
        for (String child : List.of("a", "b")) {
            project(
                    root.resolve(child),
                    parent("root", "../pom.xml"),
                    "<artifactId>" + child + "</artifactId>"
                            + plugin(VERSION, "", execution("touch", "package", "touch", "")));
        }
        Verifier verifier = build(root, "package", 3);
        for (String child : List.of("a", "b")) {
            Path target = Files.createDirectories(root.resolve(child).resolve("target"));
            Files.writeString(target.resolve("touched.txt"), "old-" + child);
        }
        verifier.addCliArgument(GROUP + ":" + PROBE + ":" + VERSION + ":aggregate");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                1,
                verifier.loadLogLines().stream()
                        .filter(line -> line.contains(":aggregate (default-cli) @ "))
                        .count());
        try (ZipFile archive = new ZipFile(root.resolve("target/aggregate.jar").toFile())) {
            for (String child : List.of("a", "b")) {
                String entry = child + "/target/touched.txt";
                try (var input = archive.getInputStream(archive.getEntry(entry))) {
                    assertEquals(child, new String(input.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    @Test
    void testDirectAggregatorGoalKeepsCommandLineSemantics() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("direct");
        project(root, "", "<artifactId>root</artifactId>");
        Verifier verifier = build(root, GROUP + ":" + PROBE + ":" + VERSION + ":aggregate");
        verifier.execute();
        verifier.verifyErrorFreeLog();
        assertTrue(Files.exists(root.resolve("target/aggregate-observed.txt")));
    }

    @Test
    void testMultipleAggregatorsPreserveInterveningGoals() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("multiple");
        project(root, "", "<artifactId>root</artifactId>" + plugin(VERSION, "",
                execution("prefix", "package", "touch", "")
                        + execution("first", "package", "aggregate", "<configuration><requireOwnTouch>true</requireOwnTouch></configuration>")
                        + execution("middle", "package", "check", "")
                        + execution("second", "package", "aggregate", "<configuration><markerName>second-aggregate.txt</markerName><expectedAggregates><expectedAggregate>target/checked.txt</expectedAggregate></expectedAggregates></configuration>")
                        + execution("suffix", "package", "check", "<configuration><expectedMarker>second-aggregate.txt</expectedMarker></configuration>")));
        for (int threads : new int[] {1, 4}) {
            Verifier verifier = build(root, "package", threads);
            verifier.execute();
            verifier.verifyErrorFreeLog();
        }
    }

    @Test
    void testEarlierChildAggregatorCompletesBeforeParent() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("nested-alias");
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", "package", "aggregate",
                        "<configuration><expectedAggregates><expectedAggregate>a/target/checked.txt</expectedAggregate></expectedAggregates></configuration>")));
        project(root.resolve("a"), parent("root", "../pom.xml"), "<artifactId>a</artifactId>"
                + plugin(VERSION, "", execution("aggregate", "prepare-package", "aggregate", "")
                        + execution("check", "package", "check", "")));
        Verifier verifier = build(root, "package", 4);
        verifier.execute();
        verifier.verifyErrorFreeLog();
    }

    @Test
    void testCompileAggregatorDoesNotBlockChildReadiness() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("readiness");
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", "compile", "aggregate",
                        "<configuration><expectedAggregates><expectedAggregate>a/target/touched.txt</expectedAggregate></expectedAggregates></configuration>")
                        + execution("check", "package", "check", "")));
        project(root.resolve("a"), parent("root", "../pom.xml"), "<artifactId>a</artifactId>"
                + "<dependencies>" + dependency("root", "pom", "") + "</dependencies>"
                + plugin(VERSION, "", execution("touch", "compile", "touch", "")));
        Verifier verifier = build(root, "package", 4);
        verifier.execute();
        verifier.verifyErrorFreeLog();
    }

    @Test
    void testConsumerWithTransitiveProducerEdgeWaitsForAggregate() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("transitive");
        project(root, "", "<artifactId>root</artifactId><modules><module>group</module><module>consumer</module></modules>");
        project(root.resolve("group"), parent("root", "../pom.xml"), "<artifactId>group</artifactId><modules><module>a</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", "package", "aggregate", "<configuration><attachArtifact>true</attachArtifact></configuration>")));
        project(root.resolve("group/a"), parent("group", "../pom.xml"), "<artifactId>a</artifactId><dependencies>" + dependency("group", "pom", "") + "</dependencies>");
        project(root.resolve("consumer"), parent("root", "../pom.xml"), "<artifactId>consumer</artifactId><dependencies>"
                + dependency("a", "pom", "") + dependency("group", "jar", "<classifier>aggregate</classifier>") + "</dependencies>"
                + plugin(VERSION, "", execution("consume", "compile", "consume", "")));
        Verifier verifier = build(root, "package", 4);
        verifier.execute();
        verifier.verifyErrorFreeLog();
        verifier.verifyTextInLog("Aggregate artifact resolved");
    }

    @Test
    void testFailureInSamePhaseSuffixPreventsLaterAggregation() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("suffix-failure");
        project(root, "", "<artifactId>root</artifactId>" + plugin(VERSION, "",
                execution("package", "package", "aggregate</goal><goal>touch", "")
                        + execution("verify", "verify", "aggregate", "<configuration><markerName>verify-aggregate.txt</markerName></configuration>")));
        Verifier verifier = build(root, "verify");
        verifier.addCliArgument("--fail-at-end");
        verifier.addCliArgument("-DfailModule=suffix-failure");
        assertThrows(VerificationException.class, verifier::execute);
        assertTrue(Files.exists(root.resolve("target/aggregate-observed.txt")));
        assertFalse(Files.exists(root.resolve("target/verify-aggregate.txt")));
    }

    @Test
    void testMixedLifecycleAndDirectAggregatorGoals() throws Exception {
        Path dir = preparePlugin();
        Path root = dir.resolve("mixed");
        project(root, "", "<artifactId>root</artifactId><modules><module>a</module></modules>"
                + plugin(VERSION, "<inherited>false</inherited>", execution("aggregate", "package", "aggregate</goal><goal>check", "")));
        project(root.resolve("a"), parent("root", "../pom.xml"), "<artifactId>a</artifactId>");
        Verifier verifier = build(root, "package", 4);
        verifier.addCliArgument(GROUP + ":" + PROBE + ":" + VERSION + ":aggregate");
        verifier.addCliArgument("verify");
        verifier.execute();
        verifier.verifyErrorFreeLog();
        verifier.verifyTextInLog("aggregate (default-cli)");
        assertTrue(Files.exists(root.resolve("target/checked.txt")));
    }

    private String dependency(String artifact, String type, String extra) {
        return "<dependency><groupId>" + GROUP + "</groupId><artifactId>" + artifact + "</artifactId><version>" + VERSION
                + "</version><type>" + type + "</type>" + extra + "</dependency>";
    }

    private Path extractPlugin() throws Exception {
        Path source = extractResources("mng-13763").resolve("plugin");
        Path dir = Files.createTempDirectory(source.getParent().getParent(), "mng-13763-ordering-");
        Path plugin = dir.resolve("plugin");
        try (var paths = Files.walk(source.resolve("src"))) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                Path copy = plugin.resolve(source.relativize(path));
                Files.createDirectories(copy.getParent());
                Files.copy(path, copy);
            }
        }
        Files.writeString(plugin.resolve("pom.xml"), Files.readString(source.resolve("pom.xml"))
                .replace("<artifactId>aggregator-probe-maven-plugin</artifactId>", "<artifactId>" + PROBE + "</artifactId>"));
        return dir;
    }

    private Path preparePlugin() throws Exception {
        Path dir = extractPlugin();
        installPlugin(dir);
        return dir;
    }

    private void installPlugin(Path dir) throws Exception {
        Verifier verifier = newVerifier(dir.resolve("plugin"));
        verifier.deleteDirectory("target");
        verifier.addCliArgument("install");
        verifier.execute();
        verifier.verifyErrorFreeLog();
    }

    private Verifier build(Path root, String phase) throws Exception {
        return build(root, phase, 1);
    }

    private Verifier build(Path root, String phase, int threads) throws Exception {
        Verifier verifier = newVerifier(root);
        try (var paths = Files.walk(root)) {
            for (Path target : paths.filter(p -> p.getFileName().toString().equals("target")).toList()) {
                verifier.deleteDirectory(root.relativize(target).toString());
            }
        }
        verifier.addCliArgument("-b");
        verifier.addCliArgument("concurrent");
        verifier.addCliArgument("-T" + threads);
        verifier.addCliArgument(phase);
        return verifier;
    }

    private void project(Path dir, String parent, String body) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
                + parent + (parent.isEmpty() ? "<groupId>" + GROUP + "</groupId><version>" + VERSION + "</version>" : "")
                + "<packaging>pom</packaging>" + body + "</project>");
    }

    private String parent(String artifact, String relativePath) {
        return "<parent><groupId>" + GROUP + "</groupId><artifactId>" + artifact + "</artifactId><version>" + VERSION
                + "</version><relativePath>" + relativePath + "</relativePath></parent>";
    }

    private String plugin(String version, String inheritance, String executions) {
        return "<build><plugins><plugin><groupId>" + GROUP + "</groupId><artifactId>" + PROBE + "</artifactId><version>"
                + version + "</version>" + inheritance + "<executions>" + executions + "</executions></plugin></plugins></build>";
    }

    private String execution(String id, String phase, String goals, String extra) {
        return "<execution><id>" + id + "</id>" + (phase == null ? "" : "<phase>" + phase + "</phase>")
                + extra + "<goals><goal>" + goals + "</goal></goals></execution>";
    }
}
