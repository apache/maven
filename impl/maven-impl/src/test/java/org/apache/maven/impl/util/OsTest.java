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
package org.apache.maven.impl.util;

import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OsTest {
    @Test
    void reportsWindowsFamilyLikeMaven3() throws Exception {
        for (String name : new String[] {"windows nt", "windows 10", "windows 11", "windows server 2025"}) {
            assertEquals("windows", familyInFreshJvm(name), name);
        }
        assertEquals("win9x", familyInFreshJvm("windows 98"));
    }

    private static String familyInFreshJvm(String osName) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String testClasses = Path.of(OsTest.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
        String classes =
                Os.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm();
        Process process = new ProcessBuilder(
                        java, "-Dpath.separator=;", "-cp", testClasses, FamilyProbe.class.getName(), classes, osName)
                .redirectErrorStream(true)
                .start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "OS probe timed out");
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(0, process.exitValue(), output);
            return output.strip();
        } finally {
            process.destroyForcibly();
        }
    }

    public static class FamilyProbe {
        public static void main(String[] args) throws Exception {
            System.setProperty("os.name", args[1]);
            try (URLClassLoader loader =
                    new URLClassLoader(new URL[] {URI.create(args[0]).toURL()}, null)) {
                Class<?> os = loader.loadClass("org.apache.maven.impl.util.Os");
                System.out.println(os.getField("OS_FAMILY").get(null));
            }
        }
    }
}
