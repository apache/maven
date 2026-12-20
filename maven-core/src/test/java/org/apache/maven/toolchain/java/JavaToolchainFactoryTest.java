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
package org.apache.maven.toolchain.java;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.maven.toolchain.MisconfiguredToolchainException;
import org.apache.maven.toolchain.model.ToolchainModel;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaToolchainFactoryTest {
    private final JavaToolchainFactory factory = new JavaToolchainFactory();

    @TempDir
    Path tempDir;

    private static ToolchainModel jdkHomeModel(String value) {
        ToolchainModel toolchainModel = new ToolchainModel();
        Xpp3Dom jdkHome = new Xpp3Dom("jdkHome");
        jdkHome.setValue(value);
        Xpp3Dom configuration = new Xpp3Dom("configuration");
        configuration.addChild(jdkHome);
        toolchainModel.setConfiguration(configuration);
        return toolchainModel;
    }

    @Test
    void emptyJdkHomeShouldThrowException() {
        MisconfiguredToolchainException exception =
                assertThrows(MisconfiguredToolchainException.class, () -> factory.createToolchain(jdkHomeModel("")));
        assertEquals("Java toolchain without the jdkHome configuration element.", exception.getMessage());
    }

    @Test
    void nonExistingJdkHomeShouldThrowException() {
        MisconfiguredToolchainException exception = assertThrows(
                MisconfiguredToolchainException.class,
                () -> factory.createToolchain(jdkHomeModel("/not-exist/jdk/home")));
        assertTrue(exception.getMessage().contains("Non-existing JDK home configuration at"), exception.getMessage());
        assertTrue(exception.getMessage().contains("not-exist"), exception.getMessage());
    }

    @Test
    void invalidJdkHomeShouldThrowMisconfiguredToolchainException() {
        MisconfiguredToolchainException exception = assertThrows(
                MisconfiguredToolchainException.class, () -> factory.createToolchain(jdkHomeModel("jdk\0home")));
        assertTrue(exception.getMessage().startsWith("Invalid JDK home configuration"), exception.getMessage());
    }

    @Test
    void jdkHomeAboveRootShouldThrowMisconfiguredToolchainException() {
        String value = File.separator + ".." + File.separator + "not-exist-jdk-home";
        MisconfiguredToolchainException exception =
                assertThrows(MisconfiguredToolchainException.class, () -> factory.createToolchain(jdkHomeModel(value)));
        assertTrue(exception.getMessage().contains("Non-existing JDK home configuration at"), exception.getMessage());
    }

    @Test
    void jdkHomeShouldBeNormalized() throws Exception {
        Path jdk = Files.createDirectories(tempDir.resolve("jdk"));
        Files.createDirectories(jdk.resolve("bin"));
        String expected = jdk.toString();

        String[] values = {
            jdk + File.separator,
            jdk + File.separator + "." + File.separator,
            jdk + File.separator + "bin" + File.separator + "..",
        };
        for (String value : values) {
            JavaToolchainImpl toolchain = (JavaToolchainImpl) factory.createToolchain(jdkHomeModel(value));
            assertEquals(expected, toolchain.getJavaHome(), value);
        }
    }

    @Test
    void currentDirectoryShouldRemainAValidJavaHome() throws Exception {
        for (String value : new String[] {".", "./", "bin/.."}) {
            JavaToolchainImpl toolchain = (JavaToolchainImpl) factory.createToolchain(jdkHomeModel(value));
            assertEquals(".", toolchain.getJavaHome(), value);
        }
    }

    @Test
    void findToolShouldResolveAgainstJavaHome() throws Exception {
        String javaHome = System.getProperty("java.home");
        JavaToolchainImpl toolchain = (JavaToolchainImpl) factory.createToolchain(jdkHomeModel(javaHome));
        assertEquals(javaHome, toolchain.getJavaHome());
        String java = toolchain.findTool("java");
        assertNotNull(java);
        assertTrue(new File(java).isAbsolute(), java);
    }
}
