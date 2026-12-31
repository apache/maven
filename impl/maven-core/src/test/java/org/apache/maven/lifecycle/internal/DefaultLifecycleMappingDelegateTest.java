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
package org.apache.maven.lifecycle.internal;

import java.util.List;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.lifecycle.Lifecycle;
import org.apache.maven.model.Build;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.BuildPluginManager;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultLifecycleMappingDelegateTest {
    @Test
    void usesExecutionPriorityForZeroAndPlainBindingsWithoutChangingTheirPhase() throws Exception {
        Lifecycle lifecycle = mock(Lifecycle.class);
        when(lifecycle.getDelegate()).thenReturn(mock(org.apache.maven.api.Lifecycle.class));
        when(lifecycle.getPhases()).thenReturn(List.of("before:all", "package", "after:all"));
        MavenProject project = new MavenProject();
        project.setBuild(new Build());
        Plugin plugin = new Plugin();
        plugin.setArtifactId("probe-plugin");
        for (String phase : List.of("after:all[200]", "after:all", "after:all[0]", "after:all[100]")) {
            PluginExecution execution = new PluginExecution();
            execution.setId(phase);
            execution.setPhase(phase);
            execution.setPriority(phase.equals("after:all") ? 150 : 1);
            execution.addGoal("probe");
            plugin.addExecution(execution);
        }
        project.getBuild().addPlugin(plugin);

        var delegate = new DefaultLifecycleMappingDelegate(mock(BuildPluginManager.class), new ReactorHookPhases());
        var mappings = delegate.calculateLifecycleMappings(mock(MavenSession.class), project, lifecycle, "package");

        assertEquals(
                List.of("after:all[0]", "after:all[100]", "after:all", "after:all[200]"),
                mappings.get("after:all").stream()
                        .map(MojoExecution::getLifecyclePhase)
                        .toList());
    }
}
