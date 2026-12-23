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

import java.io.File;

import org.junit.jupiter.api.Test;

/**
 * This is a test set for <a href="https://github.com/apache/maven/issues/14385">GH-14385</a>.
 * The consumer POM of a module must build when its grandparent is neither in the reactor nor in a
 * repository, and is only reachable through the relativePath of its parent.
 */
class MavenITgh14385ConsumerPomGrandparentRelativePathTest extends AbstractMavenIntegrationTestCase {

    MavenITgh14385ConsumerPomGrandparentRelativePathTest() {
        super("[4.0.0,)");
    }

    @Test
    void testInstallFindsGrandparentThroughRelativePath() throws Exception {
        File basedir = extractResources("gh-14385-consumer-pom-grandparent-relative-path");

        Verifier verifier = newVerifier(new File(basedir, "project").getAbsolutePath());
        verifier.addCliArgument("install");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        verifier.verifyArtifactPresent("org.apache.maven.its.consumerpom", "child", "1.0", "pom");
    }
}
