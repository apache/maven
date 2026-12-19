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
package org.apache.maven.api.build.report;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.apache.maven.api.annotations.Experimental;
import org.apache.maven.api.annotations.Immutable;
import org.apache.maven.api.annotations.Nonnull;
import org.apache.maven.api.annotations.Nullable;

/**
 * Report for a single build step in the concurrent builder's execution plan.
 * <p>
 * Steps are the atomic scheduling units of the concurrent builder. Each step
 * belongs to a module and a lifecycle phase (e.g. {@code "before:compile"},
 * {@code "compile"}, {@code "$setup$"}). Steps form a directed acyclic graph
 * via their {@link #predecessors()}, which determines the execution order.
 * <p>
 * This data is only collected when verbose step reporting is enabled
 * (e.g. via {@code -Dmaven.build.report.steps=true} or {@code -X}).
 * It enables timeline reconstruction, critical-path analysis, and
 * scheduling diagnostics.
 *
 * @since 4.2.0
 * @see BuildReport#steps()
 */
@Experimental
@Immutable
public interface StepReport {

    /**
     * The module this step belongs to, as {@code "groupId:artifactId:version"}.
     *
     * @return the module GAV, never {@code null}
     */
    @Nonnull
    String module();

    /**
     * The step name within the lifecycle (e.g. {@code "before:compile"},
     * {@code "compile"}, {@code "after:package"}, {@code "$setup$"},
     * {@code "$teardown$"}, {@code "$plan$"}).
     *
     * @return the step name, never {@code null}
     */
    @Nonnull
    String name();

    /**
     * The outcome of this step.
     *
     * @return the status, never {@code null}
     */
    @Nonnull
    BuildStatus status();

    /**
     * When this step started executing (wall-clock time).
     *
     * @return the start instant, or {@code null} if the step never started
     */
    @Nullable
    Instant startTime();

    /**
     * How long this step took to execute.
     *
     * @return the duration, never {@code null}; zero if the step was skipped
     */
    @Nonnull
    Duration duration();

    /**
     * The name of the thread that executed this step.
     *
     * @return the thread name, or {@code null} if the step was skipped
     */
    @Nullable
    String threadName();

    /**
     * The names of predecessor steps that had to complete before this step
     * could be scheduled. Each entry is formatted as
     * {@code "groupId:artifactId:version/stepName"}.
     * <p>
     * This is the scheduling dependency graph — the critical path can be
     * computed from these edges combined with the timing data.
     *
     * @return the predecessor identifiers, never {@code null}; empty for root steps
     */
    @Nonnull
    List<String> predecessors();

    /**
     * The step identifier formatted as {@code "groupId:artifactId:version/stepName"}.
     *
     * @return the step identifier, never {@code null}
     */
    @Nonnull
    default String id() {
        return module() + "/" + name();
    }
}
