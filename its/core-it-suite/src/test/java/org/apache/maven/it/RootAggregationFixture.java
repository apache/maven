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

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

final class RootAggregationFixture {
    private RootAggregationFixture() {}

    static void verifyCleanBuild(Path reactor, Verifier verifier) throws Exception {
        for (String child : new String[] {"a", "b"}) {
            Path target = Files.createDirectories(reactor.resolve(child).resolve("target"));
            Files.writeString(target.resolve("touched.txt"), "old-" + child);
            Files.createFile(target.resolve("previous-build.txt"));
        }

        verifier.addCliArguments("-Pconsume-aggregate", "clean", "verify");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        for (String child : new String[] {"a", "b"}) {
            Path target = reactor.resolve(child).resolve("target");
            assertFalse(Files.exists(target.resolve("previous-build.txt")));
            assertEquals(child, Files.readString(target.resolve("touched.txt")));
        }
        assertConsumedContributions(reactor);
        assertEquals(
                1,
                verifier.loadLogLines().stream()
                        .filter(line -> line.contains(":aggregate (aggregate) @ "))
                        .count());
    }

    static void assertConsumedContributions(Path reactor) throws Exception {
        try (var archive = FileSystems.newFileSystem(reactor.resolve("target/consumed.jar"))) {
            assertEquals("a", Files.readString(archive.getPath("/a/target/touched.txt")));
            assertEquals("b", Files.readString(archive.getPath("/b/target/touched.txt")));
        }
    }
}
