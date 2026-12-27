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

import java.util.List;

import org.apache.maven.api.MojoExecution;
import org.apache.maven.api.annotations.Consumer;
import org.apache.maven.api.annotations.Experimental;
import org.apache.maven.api.annotations.Nonnull;

/**
 * SPI for plugins to dynamically contribute dependency collection or resolution requirements
 * at build-plan construction time, overriding the static {@code @Resolution} declarations in
 * {@code plugin.xml}.
 *
 * <p>Implementations must have a public no-arg constructor, must be stateless (or cache only
 * static data), and must not use Maven session services, resolve artifacts, or access reactor
 * project outputs — only classloading and configuration introspection are permitted.
 *
 * @since 4.2.0
 */
@Experimental
@Consumer
public interface BuildPlanContributor {

    /**
     * Called at build-plan construction time for each mojo execution belonging to this plugin,
     * to determine effective dependency requirements.
     *
     * <p>Return an empty list to signal that this execution has no dependency requirements
     * (suppresses the scheduling barrier). Return the descriptor's own
     * {@code execution.descriptor().getResolutions()} mapped to {@link DependencyRequirement}
     * to keep the static defaults.
     *
     * @param execution the fully-merged mojo execution (goal, executionId, lifecyclePhase,
     *                  configuration, and descriptor are all available)
     * @return the effective dependency requirements for this execution, never {@code null}
     */
    @Nonnull
    List<DependencyRequirement> resolutions(@Nonnull MojoExecution execution);
}
