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

import java.nio.file.Paths;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An empty {@link Basedir}, on the class, an enclosing class or the method, selects the package directory of the
 * test class.
 */
@MojoTest
@Basedir
class MojoExtensionClassBasedirEmptyTest {

    @Test
    void emptyClassLevelBasedirUsesTestClassPackageDirectory() throws Exception {
        assertEquals(packageDirectory(), MojoExtension.getBasedir());
    }

    @Test
    @Basedir
    void emptyMethodLevelBasedirUsesTestClassPackageDirectory() throws Exception {
        assertEquals(packageDirectory(), MojoExtension.getBasedir());
    }

    @Nested
    class Inner {

        @Test
        void nestedClassUsesTheSamePackageDirectory() throws Exception {
            assertEquals(packageDirectory(), MojoExtension.getBasedir());
        }
    }

    private static String packageDirectory() throws Exception {
        return Paths.get(
                        MojoExtensionClassBasedirEmptyTest.class.getResource("").toURI())
                .toString();
    }
}
