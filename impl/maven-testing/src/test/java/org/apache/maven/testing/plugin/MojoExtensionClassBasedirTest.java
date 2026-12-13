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
package org.apache.maven.testing.plugin;

import java.nio.file.Path;
import java.nio.file.Paths;

import org.apache.maven.api.Project;
import org.apache.maven.api.di.Inject;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A {@link Basedir} on a test class, or on a class enclosing a {@link Nested} one, applies to its test methods.
 */
@MojoTest
@Basedir("${basedir}/target/test-classes/class-level")
class MojoExtensionClassBasedirTest {

    private static final String PLUGIN_BASEDIR =
            System.getProperty("basedir", Paths.get("").toAbsolutePath().toString());

    @Inject
    Project project;

    @Test
    void classLevelBasedirApplies() {
        assertEquals(PLUGIN_BASEDIR + "/target/test-classes/class-level", MojoExtension.getBasedir());
        assertProjectBasedir(PLUGIN_BASEDIR + "/target/test-classes/class-level");
    }

    @Test
    @Basedir("${basedir}/target/test-classes/method-level")
    void methodLevelBasedirWinsOverClassLevel() {
        assertEquals(PLUGIN_BASEDIR + "/target/test-classes/method-level", MojoExtension.getBasedir());
    }

    @Nested
    class Inner {

        @Test
        void nestedClassInheritsEnclosingClassBasedir() {
            assertEquals(PLUGIN_BASEDIR + "/target/test-classes/class-level", MojoExtension.getBasedir());
        }

        @Test
        @Basedir("${basedir}/target/test-classes/nested-method")
        void nestedMethodLevelBasedirWins() {
            assertEquals(PLUGIN_BASEDIR + "/target/test-classes/nested-method", MojoExtension.getBasedir());
        }
    }

    @Nested
    @Basedir("${basedir}/target/test-classes/nested-class")
    class InnerWithOwnBasedir {

        @Test
        void nestedClassBasedirWinsOverEnclosingClass() {
            assertEquals(PLUGIN_BASEDIR + "/target/test-classes/nested-class", MojoExtension.getBasedir());
        }
    }

    @Nested
    @SuppressWarnings("removal")
    @org.apache.maven.api.plugin.testing.Basedir("${basedir}/target/test-classes/deprecated-class")
    class InnerWithDeprecatedBasedir {

        @Test
        void deprecatedNestedClassBasedirWinsOverEnclosingClass() {
            assertEquals(PLUGIN_BASEDIR + "/target/test-classes/deprecated-class", MojoExtension.getBasedir());
        }
    }

    private void assertProjectBasedir(String expected) {
        Path actual = project.getBasedir();
        assertEquals(Paths.get(expected), actual);
    }
}
