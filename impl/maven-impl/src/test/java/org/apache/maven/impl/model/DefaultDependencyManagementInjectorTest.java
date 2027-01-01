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
package org.apache.maven.impl.model;

import java.util.List;

import org.apache.maven.api.Session;
import org.apache.maven.api.model.Dependency;
import org.apache.maven.api.model.DependencyManagement;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.services.ModelBuilderRequest;
import org.apache.maven.api.services.ModelProblemCollector;
import org.apache.maven.impl.standalone.ApiRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultDependencyManagementInjectorTest {

    private Session session;

    @BeforeEach
    void setup() {
        session = ApiRunner.createSession();
    }

    @Test
    void matchesTestJarDependencyWithManagedJarAndTestsClassifier() {
        Dependency managedDependency = Dependency.newBuilder()
                .groupId("org.example")
                .artifactId("lib")
                .type("jar")
                .classifier("tests")
                .version("2.0")
                .scope("test")
                .build();

        Dependency directDependency = Dependency.newBuilder()
                .groupId("org.example")
                .artifactId("lib")
                .type("test-jar")
                .build();

        DependencyManagement dependencyManagement = DependencyManagement.newBuilder()
                .dependencies(List.of(managedDependency))
                .build();

        Model model = Model.newBuilder()
                .dependencyManagement(dependencyManagement)
                .dependencies(List.of(directDependency))
                .build();

        ModelBuilderRequest request = mock(ModelBuilderRequest.class);
        when(request.session()).thenReturn(session);

        ModelProblemCollector problems = mock(ModelProblemCollector.class);

        DefaultDependencyManagementInjector injector = new DefaultDependencyManagementInjector();

        Model result = injector.injectManagement(model, request, problems);

        Dependency resultDependency = result.getDependencies().get(0);

        assertEquals("2.0", resultDependency.getVersion());
        assertEquals("test", resultDependency.getScope());
    }

    @Test
    void explicitClassifierOverridesDefaultTypeClassifier() {
        Dependency managedDependency = Dependency.newBuilder()
                .groupId("org.example")
                .artifactId("lib")
                .type("jar")
                .classifier("custom")
                .version("2.0")
                .scope("test")
                .build();

        Dependency directDependency = Dependency.newBuilder()
                .groupId("org.example")
                .artifactId("lib")
                .type("test-jar")
                .classifier("custom")
                .build();

        DependencyManagement dependencyManagement = DependencyManagement.newBuilder()
                .dependencies(List.of(managedDependency))
                .build();

        Model model = Model.newBuilder()
                .dependencyManagement(dependencyManagement)
                .dependencies(List.of(directDependency))
                .build();

        ModelBuilderRequest request = mock(ModelBuilderRequest.class);
        when(request.session()).thenReturn(session);

        ModelProblemCollector problems = mock(ModelProblemCollector.class);

        DefaultDependencyManagementInjector injector = new DefaultDependencyManagementInjector();

        Model result = injector.injectManagement(model, request, problems);

        Dependency resultDependency = result.getDependencies().get(0);

        assertEquals("2.0", resultDependency.getVersion());
        assertEquals("test", resultDependency.getScope());
    }
}
