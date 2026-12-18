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
package org.apache.maven.project;

import java.util.List;

/**
 * Signals a cycle between the projects of a reactor.
 * <p>
 * Extends the plexus-utils exception that Maven 3 declared before, so code that catches that type keeps working.
 * Catch this type instead: Maven 4 throws it too, without the plexus-utils superclass.
 * Use {@link #getCycle()} and {@link #getMessage()}: {@code cycleToString()} comes from the plexus-utils superclass and
 * does not exist in Maven 4.
 *
 * @since 3.9.17
 */
public class CycleDetectedException extends org.codehaus.plexus.util.dag.CycleDetectedException {
    private static final long serialVersionUID = 1L;

    public CycleDetectedException(String message, List<String> cycle) {
        super(message, cycle);
    }
}
