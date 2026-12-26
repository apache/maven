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

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Verifies that Maven Site reuses prerequisites completed by the main build. */
class MavenITgh14176ReportForkTest extends AbstractMavenIntegrationTestCase {
    @Test
    void siteReusesCompiledClassesButKeepsDifferentlyConfiguredTestFork() throws Exception {
        Verifier verifier = newVerifier(extractResources("gh-14176-report-fork"));
        verifier.addCliArgument("clean");
        verifier.addCliArgument("test");
        verifier.addCliArgument("site");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        List<String> log = verifier.loadLogLines();
        assertEquals(1, executions(log, "compile", "default-compile"));
        assertEquals(1, executions(log, "testCompile", "default-testCompile"));
        // Surefire Report injects testFailureIgnore in its fork.
        assertEquals(2, executions(log, "test", "default-test"));
        verifier.verifyFilePresent("target/site/surefire.html");
    }

    @Test
    void concurrentBuilderReusesCompletedPrerequisites() throws Exception {
        Verifier verifier = newVerifier(extractResources("gh-14176-report-fork"));
        verifier.addCliArgument("-b");
        verifier.addCliArgument("concurrent");
        verifier.addCliArgument("clean");
        verifier.addCliArgument("test");
        verifier.addCliArgument("site");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        List<String> log = verifier.loadLogLines();
        assertEquals(1, executions(log, "compile", "default-compile"));
        assertEquals(1, executions(log, "testCompile", "default-testCompile"));
        // Surefire Report injects testFailureIgnore in its fork.
        assertEquals(2, executions(log, "test", "default-test"));
        verifier.verifyFilePresent("target/site/surefire.html");
    }

    @Test
    void siteAloneStillRunsPrerequisites() throws Exception {
        Verifier verifier = newVerifier(extractResources("gh-14176-report-fork"));
        verifier.addCliArgument("clean");
        verifier.addCliArgument("site");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        List<String> log = verifier.loadLogLines();
        assertEquals(1, executions(log, "compile", "default-compile"));
        assertEquals(1, executions(log, "testCompile", "default-testCompile"));
        assertEquals(1, executions(log, "test", "default-test"));
        verifier.verifyFilePresent("target/site/surefire.html");
    }

    private static long executions(List<String> log, String goal, String id) {
        String entry = ":" + goal + " (" + id + ") @ report-fork ---";
        return log.stream().filter(line -> line.contains(entry)).count();
    }
}
