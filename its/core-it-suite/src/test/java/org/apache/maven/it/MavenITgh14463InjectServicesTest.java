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

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * This is a test set for <a href="https://github.com/apache/maven/issues/14463">GH-14463</a>.
 * Services implemented as Sisu components must be injectable into a Maven 4 mojo together.
 */
class MavenITgh14463InjectServicesTest extends AbstractMavenIntegrationTestCase {

    @Test
    void testServicesAreInjected() throws Exception {
        Path basedir = extractResources("gh-14463-inject-services");

        Verifier verifier = newVerifier(basedir);
        verifier.deleteArtifacts("org.apache.maven.its.gh14463");
        verifier.addCliArgument("install");
        verifier.execute();
        verifier.verifyErrorFreeLog();

        verifier = newVerifier(basedir);
        verifier.setLogFileName("log-check.txt");
        verifier.addCliArgument("org.apache.maven.its.gh14463:inject-services-maven-plugin:0.1.0-SNAPSHOT:check");
        verifier.execute();
        verifier.verifyErrorFreeLog();
        verifier.verifyTextInLog("gh-14463: all services injected");
    }
}
