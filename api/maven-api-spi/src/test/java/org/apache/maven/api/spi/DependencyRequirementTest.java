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
package org.apache.maven.api.spi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DependencyRequirementTest {

    @Test
    void collectFactoryReturnsEmptyPathScope() {
        DependencyRequirement req = DependencyRequirement.collect();
        assertEquals("collect", req.requestType());
        assertEquals("", req.pathScope());
    }

    @Test
    void flattenFactoryPreservesPathScope() {
        DependencyRequirement req = DependencyRequirement.flatten("test-runtime");
        assertEquals("flatten", req.requestType());
        assertEquals("test-runtime", req.pathScope());
    }

    @Test
    void resolveFactoryPreservesPathScope() {
        DependencyRequirement req = DependencyRequirement.resolve("main-compile");
        assertEquals("resolve", req.requestType());
        assertEquals("main-compile", req.pathScope());
    }

    @Test
    void factoriesRejectNullPathScope() {
        assertThrows(NullPointerException.class, () -> DependencyRequirement.flatten(null));
        assertThrows(NullPointerException.class, () -> DependencyRequirement.resolve(null));
    }

    @Test
    void valueSemanticsMatchRecordContract() {
        DependencyRequirement a = DependencyRequirement.resolve("test-runtime");
        DependencyRequirement b = DependencyRequirement.resolve("test-runtime");
        DependencyRequirement c = DependencyRequirement.flatten("test-runtime");

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals(a.toString(), b.toString());
        assertNotEquals(a, c);
    }
}
