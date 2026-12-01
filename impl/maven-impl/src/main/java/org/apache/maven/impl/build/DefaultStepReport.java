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
package org.apache.maven.impl.build;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.apache.maven.api.build.report.BuildStatus;
import org.apache.maven.api.build.report.StepReport;

/**
 * Internal immutable implementation of {@code StepReport}.
 *
 * @param module       the GAV coordinates of the module this step belongs to
 * @param name         the step name (e.g. a lifecycle phase or mojo key)
 * @param status       the execution status of this step
 * @param startTime    the instant this step started executing, or {@code null} if not captured
 * @param duration     the wall-clock duration of this step
 * @param threadName   the name of the thread that executed this step, or {@code null} if not captured
 * @param predecessors the step keys that this step depended on
 */
public record DefaultStepReport(
        String module,
        String name,
        BuildStatus status,
        Instant startTime,
        Duration duration,
        String threadName,
        List<String> predecessors)
        implements StepReport {

    public DefaultStepReport {
        predecessors = List.copyOf(predecessors);
    }
}
