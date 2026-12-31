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
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MavenITPriorityRootAggregationTest extends AbstractMavenIntegrationTestCase {
    @Test
    void sequential(@TempDir Path reactor) throws Exception {
        verifyPriorities(reactor, "singlethreaded", "-T1");
    }

    @Test
    void legacyParallel(@TempDir Path reactor) throws Exception {
        verifyPriorities(reactor, "multithreaded", "-T2");
    }

    @Test
    void concurrent(@TempDir Path reactor) throws Exception {
        verifyPriorities(reactor, "concurrent", "-T2");
    }

    private void verifyPriorities(Path reactor, String builder, String threads) throws Exception {
        Verifier installer = newVerifier(extractResources("mng-13763").resolve("plugin"));
        installer.addCliArgument("install");
        installer.execute();
        installer.verifyErrorFreeLog();

        Path fixture = extractResources("sequential-root-aggregation");
        for (String relative : List.of("pom.xml", "a/pom.xml", "b/pom.xml")) {
            Path destination = reactor.resolve(relative);
            Files.createDirectories(destination.getParent());
            Files.copy(fixture.resolve(relative), destination);
        }
        for (String child : List.of("a", "b")) {
            Path target = Files.createDirectories(reactor.resolve(child).resolve("target"));
            Files.writeString(target.resolve("touched.txt"), "old-" + child);
        }

        Verifier verifier = newVerifier(reactor);
        verifier.addCliArguments(
                "--builder",
                builder,
                threads,
                "-Pconsume-aggregate",
                "-DaggregationPhase=after:all[100]",
                "-DconsumerPhase=after:all[200]",
                "package");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        assertEquals(
                List.of("cleanup", "aggregate", "consume"),
                verifier.loadLogLines().stream()
                        .filter(line -> line.contains(") @ root ---"))
                        .map(line -> line.substring(line.lastIndexOf('(') + 1, line.indexOf(") @ root")))
                        .filter(id -> List.of("cleanup", "aggregate", "consume").contains(id))
                        .toList());
        RootAggregationFixture.assertConsumedContributions(reactor);
    }
}
