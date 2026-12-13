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

import org.apache.maven.testing.plugin.ExpressionEvaluatorTest.ExpressionEvaluatorMojo;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A {@link MojoParameter} on a test class, or on a class enclosing a {@link Nested} one, applies to its test methods.
 */
@MojoTest
@MojoParameter(name = "param", value = "classValue")
@MojoParameter(name = "param2", value = "classValue2")
class MojoExtensionClassMojoParameterTest {

    private static final String COORDINATES = "test:test-plugin:0.0.1-SNAPSHOT:goal";

    @Test
    @InjectMojo(goal = COORDINATES)
    void classLevelValueApplies(ExpressionEvaluatorMojo mojo) throws Exception {
        assertEquals("classValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
        assertEquals("classValue2", MojoExtension.getVariableValueFromObject(mojo, "param2"));
    }

    @Test
    @InjectMojo(goal = COORDINATES)
    @MojoParameter(name = "param", value = "methodValue")
    void methodLevelValueWinsOverClassLevel(ExpressionEvaluatorMojo mojo) throws Exception {
        assertEquals("methodValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
        assertEquals("classValue2", MojoExtension.getVariableValueFromObject(mojo, "param2"));
    }

    @Test
    @MojoParameter(name = "param", value = "methodValue")
    void parameterLevelValueWinsOverMethodLevel(
            @InjectMojo(goal = COORDINATES) @MojoParameter(name = "param", value = "parameterValue")
                    ExpressionEvaluatorMojo mojo)
            throws Exception {
        assertEquals("parameterValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
    }

    @Nested
    class Inner {

        @Test
        @InjectMojo(goal = COORDINATES)
        void enclosingClassValueApplies(ExpressionEvaluatorMojo mojo) throws Exception {
            assertEquals("classValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
        }
    }

    @Nested
    @MojoParameter(name = "param", value = "nestedValue")
    class InnerWithOwnValue {

        @Test
        @InjectMojo(goal = COORDINATES)
        void nestedClassValueWinsOverEnclosingClass(ExpressionEvaluatorMojo mojo) throws Exception {
            assertEquals("nestedValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
            assertEquals("classValue2", MojoExtension.getVariableValueFromObject(mojo, "param2"));
        }
    }
}
