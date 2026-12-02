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
package org.apache.maven.cling.invoker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.maven.api.settings.Activation;
import org.apache.maven.api.settings.ActivationFile;
import org.apache.maven.api.settings.ActivationOS;
import org.apache.maven.api.settings.ActivationProperty;
import org.apache.maven.api.settings.Extension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtensionActivationEvaluatorTest {

    private static final Map<String, String> SYSTEM_PROPS =
            Map.of("java.version", "21.0.1", "os.name", "Mac OS X", "os.arch", "aarch64", "os.version", "14.0");

    private Extension ext(Activation activation) {
        return Extension.newBuilder().id("g:a:1").activation(activation).build();
    }

    @Test
    void noActivationMeansAlwaysActive() {
        Extension ext = Extension.newBuilder().id("g:a:1").build();
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void activeByDefault() {
        Extension ext = ext(Activation.newBuilder().activeByDefault(true).build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void emptyActivationNotActive() {
        Extension ext = ext(Activation.newBuilder().build());
        assertFalse(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void propertyPresentActivates() {
        Activation activation = Activation.newBuilder()
                .property(ActivationProperty.newBuilder().name("timeline").build())
                .build();
        Extension ext = ext(activation);

        assertFalse(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of("timeline", "true"), SYSTEM_PROPS));
    }

    @Test
    void propertyValueMustMatch() {
        Activation activation = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("env")
                        .value("prod")
                        .build())
                .build();
        Extension ext = ext(activation);

        assertFalse(ExtensionActivationEvaluator.isActive(ext, Map.of("env", "dev"), SYSTEM_PROPS));
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of("env", "prod"), SYSTEM_PROPS));
    }

    @Test
    void negatedPropertyName() {
        Activation activation = Activation.newBuilder()
                .property(ActivationProperty.newBuilder().name("!skipExt").build())
                .build();
        Extension ext = ext(activation);

        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
        assertFalse(ExtensionActivationEvaluator.isActive(ext, Map.of("skipExt", "true"), SYSTEM_PROPS));
    }

    @Test
    void jdkVersionMatch() {
        Extension ext = ext(Activation.newBuilder().jdk("21").build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));

        Extension ext17 = ext(Activation.newBuilder().jdk("17").build());
        assertFalse(ExtensionActivationEvaluator.isActive(ext17, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void jdkVersionRange() {
        Extension ext = ext(Activation.newBuilder().jdk("[17,)").build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));

        Extension extOld = ext(Activation.newBuilder().jdk("[,11]").build());
        assertFalse(ExtensionActivationEvaluator.isActive(extOld, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void jdkMalformedDoesNotCrash() {
        Extension ext = ext(Activation.newBuilder().jdk("abc").build());
        assertFalse(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void osFamily() {
        Extension ext = ext(Activation.newBuilder()
                .os(ActivationOS.newBuilder().family("mac").build())
                .build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));

        Extension extWindows = ext(Activation.newBuilder()
                .os(ActivationOS.newBuilder().family("windows").build())
                .build());
        assertFalse(ExtensionActivationEvaluator.isActive(extWindows, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void fileExists(@TempDir Path tempDir) throws IOException {
        Path existing = Files.createFile(tempDir.resolve("marker.txt"));

        Extension ext = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder().exists(existing.toString()).build())
                .build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));

        Extension extMissing = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder()
                        .exists(tempDir.resolve("nope.txt").toString())
                        .build())
                .build());
        assertFalse(ExtensionActivationEvaluator.isActive(extMissing, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void fileMissing(@TempDir Path tempDir) throws IOException {
        Extension ext = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder()
                        .missing(tempDir.resolve("absent.txt").toString())
                        .build())
                .build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));

        Path existing = Files.createFile(tempDir.resolve("present.txt"));
        Extension extPresent = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder().missing(existing.toString()).build())
                .build());
        assertFalse(ExtensionActivationEvaluator.isActive(extPresent, Map.of(), SYSTEM_PROPS));
    }

    @Test
    void fileExistsWithPropertyInterpolation(@TempDir Path tempDir) throws IOException {
        Path existing = Files.createFile(tempDir.resolve("marker.txt"));

        // ${my.dir} resolved from user properties
        Map<String, String> userProps = Map.of("my.dir", tempDir.toString());
        Extension ext = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder().exists("${my.dir}/marker.txt").build())
                .build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, userProps, SYSTEM_PROPS));

        // absent file → isActive false
        Extension extMissing = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder().exists("${my.dir}/absent.txt").build())
                .build());
        assertFalse(ExtensionActivationEvaluator.isActive(extMissing, userProps, SYSTEM_PROPS));
    }

    @Test
    void fileMissingWithPropertyInterpolation(@TempDir Path tempDir) throws IOException {
        // absent file + interpolation → true
        Map<String, String> sysProps = Map.of(
                "java.version", "21.0.1",
                "os.name", "Mac OS X",
                "os.arch", "aarch64",
                "os.version", "14.0",
                "my.home", tempDir.toString());
        Extension ext = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder()
                        .missing("${my.home}/absent.txt")
                        .build())
                .build());
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), sysProps));

        // present file + interpolation → false
        Files.createFile(tempDir.resolve("present.txt"));
        Extension extPresent = ext(Activation.newBuilder()
                .file(ActivationFile.newBuilder()
                        .missing("${my.home}/present.txt")
                        .build())
                .build());
        assertFalse(ExtensionActivationEvaluator.isActive(extPresent, Map.of(), sysProps));
    }

    @Test
    void mavenVersionRangeActivation() {
        Map<String, String> sysPropsWithMaven = Map.of(
                "java.version", "21.0.1",
                "os.name", "Mac OS X",
                "os.arch", "aarch64",
                "os.version", "14.0",
                "maven.version", "4.1.0");

        // Range [4.0.0,5.0.0) contains 4.1.0 → active
        Activation inRange = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("maven.version")
                        .value("[4.0.0,5.0.0)")
                        .build())
                .build();
        assertTrue(ExtensionActivationEvaluator.isActive(ext(inRange), Map.of(), sysPropsWithMaven));

        // Range [5.0.0,) does not contain 4.1.0 → inactive
        Activation outOfRange = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("maven.version")
                        .value("[5.0.0,)")
                        .build())
                .build();
        assertFalse(ExtensionActivationEvaluator.isActive(ext(outOfRange), Map.of(), sysPropsWithMaven));
    }

    @Test
    void mavenVersionRangeNegated() {
        Map<String, String> sysPropsWithMaven = Map.of(
                "java.version", "21.0.1",
                "os.name", "Mac OS X",
                "os.arch", "aarch64",
                "os.version", "14.0",
                "maven.version", "4.1.0");

        // !(range) — !([4.0.0,5.0.0)) means NOT in range: 4.1.0 IS in range → false
        Activation negatedInRange = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("maven.version")
                        .value("![4.0.0,5.0.0)")
                        .build())
                .build();
        assertFalse(ExtensionActivationEvaluator.isActive(ext(negatedInRange), Map.of(), sysPropsWithMaven));

        // !([5.0.0,)) means NOT in range: 4.1.0 is NOT in [5.0.0,) → true
        Activation negatedOutOfRange = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("maven.version")
                        .value("![5.0.0,)")
                        .build())
                .build();
        assertTrue(ExtensionActivationEvaluator.isActive(ext(negatedOutOfRange), Map.of(), sysPropsWithMaven));
    }

    @Test
    void mavenVersionMalformedRangeDoesNotCrash() {
        Map<String, String> sysPropsWithMaven = Map.of(
                "java.version", "21.0.1",
                "os.name", "Mac OS X",
                "os.arch", "aarch64",
                "os.version", "14.0",
                "maven.version", "4.1.0");

        Activation malformed = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("maven.version")
                        .value("[bad-range")
                        .build())
                .build();
        assertFalse(ExtensionActivationEvaluator.isActive(ext(malformed), Map.of(), sysPropsWithMaven));
    }

    @Test
    void interpolatePathLeavesUnknownRefsUnchanged() {
        Map<String, String> empty = Map.of();
        assertEquals(
                "${unknown}/.m2/marker",
                ExtensionActivationEvaluator.interpolatePath("${unknown}/.m2/marker", empty, empty));
    }

    @Test
    void multipleConditionsAllMustMatch() {
        Activation activation = Activation.newBuilder()
                .jdk("21")
                .property(ActivationProperty.newBuilder().name("timeline").build())
                .build();
        Extension ext = ext(activation);

        assertFalse(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of("timeline", "true"), SYSTEM_PROPS));
    }

    @Test
    void propertyFromSystemProperties() {
        Activation activation = Activation.newBuilder()
                .property(ActivationProperty.newBuilder()
                        .name("java.version")
                        .value("21.0.1")
                        .build())
                .build();
        Extension ext = ext(activation);

        assertTrue(ExtensionActivationEvaluator.isActive(ext, Map.of(), SYSTEM_PROPS));
    }
}
