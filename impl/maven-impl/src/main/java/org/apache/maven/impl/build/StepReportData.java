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

import java.util.List;

import org.apache.maven.api.build.report.StepReport;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Singleton;

/**
 * Shared holder for step reports, populated by the concurrent builder
 * after execution and read by {@link BuildReportCollector}.
 */
@Named
@Singleton
public class StepReportData {

    private volatile List<StepReport> steps;

    public void setSteps(List<StepReport> steps) {
        this.steps = steps;
    }

    public List<StepReport> getSteps() {
        List<StepReport> s = steps;
        return s != null ? s : List.of();
    }

    public void clear() {
        this.steps = null;
    }
}
