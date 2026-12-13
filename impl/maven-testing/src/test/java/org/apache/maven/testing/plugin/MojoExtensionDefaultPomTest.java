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

import org.apache.maven.api.Project;
import org.apache.maven.api.di.Inject;
import org.apache.maven.api.plugin.testing.ExpressionEvaluatorTest.ExpressionEvaluatorMojo;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An {@link InjectMojo} without a {@code pom} reads {@code pom.xml} from the basedir only when {@link Basedir} is set.
 */
@MojoTest
class MojoExtensionDefaultPomTest {

    private static final String COORDINATES = "test:test-plugin:0.0.1-SNAPSHOT:goal";

    @Inject
    Project project;

    @Test
    @InjectMojo(goal = COORDINATES)
    void withoutBasedirKeepsTheDefaultProject(ExpressionEvaluatorMojo mojo) {
        // not the plugin's own POM in the plugin basedir
        assertEquals("myArtifactId", project.getModel().getArtifactId());
    }

    @Test
    @InjectMojo(goal = COORDINATES)
    @Basedir("${basedir}/target/test-classes/default-pom")
    void methodLevelBasedirReadsItsPom(ExpressionEvaluatorMojo mojo) {
        assertEquals("basedirArtifactId", project.getModel().getArtifactId());
    }

    @Test
    @Basedir("${basedir}/target/test-classes/default-pom")
    void parameterLevelInjectMojoReadsTheBasedirPom(@InjectMojo(goal = COORDINATES) ExpressionEvaluatorMojo mojo) {
        assertEquals("basedirArtifactId", project.getModel().getArtifactId());
    }

    @Nested
    @Basedir("${basedir}/target/test-classes/default-pom")
    class WithClassLevelBasedir {

        @Inject
        Project project;

        @Test
        @InjectMojo(goal = COORDINATES)
        void classLevelBasedirReadsItsPom(ExpressionEvaluatorMojo mojo) {
            assertEquals("basedirArtifactId", project.getModel().getArtifactId());
        }
    }
}
