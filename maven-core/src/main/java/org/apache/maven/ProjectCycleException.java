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
package org.apache.maven;

import org.apache.maven.project.CycleDetectedException;

/**
 * @author jdcasey
 */
public class ProjectCycleException extends BuildFailureException {
    public ProjectCycleException(String message) {
        super(message);
    }

    /**
     * @since 3.9.17
     */
    public ProjectCycleException(String message, CycleDetectedException cause) {
        super(message, cause);
    }

    /**
     * @deprecated takes the plexus-utils exception, which Maven 4 no longer uses; use
     *             {@link #ProjectCycleException(String, CycleDetectedException)}.
     */
    @Deprecated
    public ProjectCycleException(String message, org.codehaus.plexus.util.dag.CycleDetectedException cause) {
        super(message, cause);
    }
}
